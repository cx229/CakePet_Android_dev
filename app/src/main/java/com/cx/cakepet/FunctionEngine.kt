package com.cx.cakepet

import org.json.JSONObject
import kotlin.random.Random

/** One dispatcher per runtime object. No function ID is used as a persistent state. */
internal class FunctionEngine(
    root: JSONObject,
    private val registry: EngineRegistry,
    private val scope: String = "role",
    private val random: Random = Random.Default,
    private val variableStore: RuntimeVariableStore = RuntimeVariableStore()
) {
    private data class Definition(val id: String, val conditions: JSONObject,
                                  val actions: List<JSONObject>, val probability: Any?, val continuation: JSONObject?)
    private val definitions = linkedMapOf<String, Definition>()
    private val rules = mutableListOf<JSONObject>()
    private val activeConditions = mutableMapOf<String, Boolean>()
    private val userValues get() = variableStore.values
    private val variableTypes get() = variableStore.types
    private val registeredVariables = mutableSetOf<String>()
    private val variableDefaults = mutableMapOf<String, Any?>()
    private val objectKinds = mutableMapOf<String, String>()
    private fun stored(value: Any?): Any? {
        val objectValue = value as? Map<*, *> ?: return value
        val identity = objectValue["object"] ?: return null
        val source = objectValue["source"] as? String ?: "food"
        return RuntimeVariableStore.ObjectRef(source, identity)
    }
    private fun assign(name: String, value: Any?) {
        if (name !in variableTypes) return
        val candidate = stored(value)
        val valid = candidate == null || when (variableTypes[name]) {
            "object" -> candidate is RuntimeVariableStore.ObjectRef &&
                (objectKinds[name].let { it == null || it == "any" || it == candidate.source })
            "number" -> candidate is Number
            "boolean" -> candidate is Boolean
            "string" -> candidate is String
            else -> false
        }
        if (valid) userValues[name] = candidate
    }
    private fun resolve(value: Any?): Any? =
        if (value is RuntimeVariableStore.ObjectRef) (registry.queries[value.source] ?: variableStore.queries[value.source])?.read()?.firstOrNull { it["object"] === value.identity }
        else value
    private data class Dispatch(val event: String, val payload: Map<String, Any?>, val onlyFunction: String?)
    private val pending = java.util.ArrayDeque<Dispatch>()
    private var dispatching = false
    private var settingChain: Any? = null

    fun reload(authoredRoot: JSONObject) {
        val root = CompoundConditions.expandedRoot(authoredRoot)
        val previousTypes = variableTypes.toMap()
        val previousValues = userValues.toMap()
        val previousDefinitions = definitions.toMap()
        val previousActive = activeConditions.toMap()
        definitions.clear(); rules.clear(); activeConditions.clear()
        variableTypes.clear(); userValues.clear(); variableDefaults.clear(); objectKinds.clear()
        registeredVariables.forEach { registry.variables.remove("self.vars.$it") }
        registeredVariables.clear()
        variableStore.queries.putAll(registry.queries)
        root.optJSONObject("variables")?.let { vars ->
            for (name in vars.keys()) {
                val definition = vars.optJSONObject(name) ?: continue
                val type = definition.optString("type")
                if (type !in setOf("object", "number", "boolean", "string")) continue
                variableTypes[name] = type
                if (type == "object") objectKinds[name] = definition.optString("objectKind","any")
                variableDefaults[name] = definition.opt("default").takeUnless { it == JSONObject.NULL }
                if (previousTypes[name] == type) userValues[name] = previousValues[name]
                else assign(name, definition.opt("default").takeUnless { it == JSONObject.NULL })
                registeredVariables.add(name)
                registry.userVariable("self.vars.$name", definition.optString("name", name)) { resolve(userValues[name]) }
            }
        }
        root.optJSONObject("functions")?.let { fs ->
            for (id in fs.keys().asSequence().sorted()) {
                val f = fs.optJSONObject(id) ?: continue
                if (f.optString("scope", "role") != scope) continue
                val condition = f.optJSONObject("conditions") ?: continue
                val arr = f.optJSONArray("actions") ?: continue
                val actions = EngineRegistry.objects(arr)
                if (!ConditionEvaluator.valid(condition, registry) ||
                    f.optJSONObject("continuation")?.has("invalidCompound")==true ||
                    actions.size != arr.length() || actions.isEmpty() ||
                    !actions.all { action -> registry.supportsAction(action) &&
                        (!action.has("conditions") || action.optJSONObject("conditions")?.let { ConditionEvaluator.valid(it, registry, ConditionEvaluator.queryOutputs(condition)) } == true) }) {
                    android.util.Log.w("FunctionEngine", "Unsupported function: $id")
                    continue
                }
                definitions[id] = Definition(id, condition, actions, f.opt("probability") ?: 1.0, f.optJSONObject("continuation")?.takeIf { ConditionEvaluator.valid(it, registry) })
                if (previousDefinitions[id]?.conditions?.toString() == condition.toString()) activeConditions[id] = previousActive[id] == true
            }
        }
        root.optJSONObject("rules")?.let { rs ->
            for (id in rs.keys().asSequence().sorted()) {
                val rule = rs.optJSONObject(id) ?: continue
                if (rule.optString("scope").isNotBlank() && rule.optString("scope") != scope) continue
                val condition = rule.optJSONObject("conditions") ?: continue
                if (ConditionEvaluator.valid(condition, registry)) rules += rule
            }
        }
    }

    init {
        // Runtime bindings belong to the engine instance, not the reloadable pack.
        registry.action("variable.set") { a, c ->
            val name = a.optString("variable").removePrefix("self.vars.")
            val raw = a.opt("value")
            val initial = raw is JSONObject && raw.optBoolean("initial")
            val operation = a.optString("operation", "set")
            val value = when {
                initial || operation == "reset" -> variableDefaults[name]
                operation == "toggle" -> (userValues[name] as? Boolean)?.not() ?: return@action
                operation in setOf("add", "subtract", "multiply", "divide") -> {
                    val current = (userValues[name] as? Number)?.toDouble() ?: return@action
                    val operand = c.number(raw) ?: return@action
                    val symbol = when (operation) { "add" -> "+"; "subtract" -> "-"; "multiply" -> "*"; else -> "/" }
                    FunctionContext.arithmetic(symbol, current, operand) ?: return@action
                }
                operation == "set" -> c.value(raw) ?: return@action
                else -> return@action
            }
            assign(name, value)
            if (name in variableTypes) c.updateValue("self.vars.$name", resolve(userValues[name]))
        }
        registry.action("variable.clear") { a, c ->
            val name = a.optString("variable").removePrefix("self.vars.")
            assign(name, null)
            if (name in variableTypes) c.updateValue("self.vars.$name", null)
        }
        reload(root)
    }

    fun dispatch(event: String, payload: Map<String, Any?> = emptyMap(), onlyFunction: String? = null) {
        require(event in registry.events) { "Unregistered event: $event" }
        val inherited = if (settingChain!=null && "_settingChain" !in payload) payload + ("_settingChain" to settingChain) else payload
        pending.addLast(Dispatch(event, inherited.toMap(), onlyFunction))
        if (dispatching) return
        dispatching = true
        try {
            var budget = 128
            while (pending.isNotEmpty() && budget-- > 0) {
                val (id, data, requestedFunction) = pending.removeFirst()
                settingChain=data["_settingChain"]
                val snapshot = registry.variables.mapValues { it.value.read() }
                val querySnapshot = registry.queries.mapValues { (_, source) ->
                    val objects = source.read()
                    EngineRegistry.QuerySource({ objects }, source.selectors)
                }
                // A stored identity can still match the object that just left or was
                // consumed. This fallback exists only in the event context.
                val eventObjects=data.values.filterIsInstance<Map<*, *>>().filter { it["object"]!=null }
                val eventValues=snapshot.toMutableMap()
                val vanished=mutableMapOf<String,Any?>()
                userValues.forEach { (name,value) ->
                    val key="self.vars.$name"
                    if(value is RuntimeVariableStore.ObjectRef && snapshot[key]==null) {
                        eventObjects.firstOrNull { it["object"]===value.identity && it["source"]==value.source }?.let {
                            eventValues[key]=it; vanished[key]=it
                        }
                    }
                }
                val ctx = FunctionContext(id, data, eventValues, querySnapshot)
                // Every candidate sees the same pre-action snapshot. OR branches
                // produce at most one execution of a function per dispatch.
                val policy = EngineRegistry.Catalog.eventDefinitions[id]?.dispatchPolicy ?: "event"
                val stateScan = policy == "scan"
                val refresh = policy == "selection" || policy == "refresh"
                val stateContext = FunctionContext(null, emptyMap(), snapshot, querySnapshot)
                val contexts = mutableMapOf<String, FunctionContext>()
                val continuing = mutableSetOf<String>()
                val explicitEvents = mutableSetOf<String>()
                // Snapshot once: later functions in this dispatch still obey the authored serial merge.
                val protectedPresentation = registry.isPresentationProtected?.invoke() == true
                val eligible = definitions.values.filter {
                    if (requestedFunction != null && it.id != requestedFunction) return@filter false
                    val local = ctx.fork()
                    if (policy == "selection" && it.continuation?.let { guard -> ConditionEvaluator.matches(guard, local) } == true) {
                        contexts[it.id] = local
                        continuing.add(it.id)
                        return@filter true
                    }
                    val stateLocal = stateContext.fork()
                    val condition = ConditionEvaluator.matches(it.conditions, local)
                    val state = ConditionEvaluator.matches(it.conditions, stateLocal)
                    if (condition && local.matchedEvent) explicitEvents.add(it.id)
                    contexts[it.id] = if (condition && local.matchedEvent) local else if (state) stateLocal else local
                    val prior = activeConditions[it.id] == true
                    if (stateScan || refresh) activeConditions[it.id] = state
                    val presentation = it.actions.all { action ->
                        registry.isPresentation(action.optString("type"))
                    }
                    val trigger = if (stateScan) (condition && local.matchedEvent) || (state && !prior)
                        else condition && (local.matchedEvent || (refresh && state && (presentation || !prior)))
                    trigger && random.nextDouble() < (contexts.getValue(it.id).number(it.probability) ?: 0.0).coerceIn(0.0, 1.0)
                }.map { it.id }
                val matched = RuleEngine.effective(rules.filter { ConditionEvaluator.matches(it.getJSONObject("conditions"), ctx.fork()) })
                val selected = RuleEngine.select(eligible, matched, random)
                val sharedWrites = linkedMapOf<String, Any?>()
                val resourceOwners = linkedMapOf<String, String>()
                var animationStarted = false
                var thinkingStarted = false
                val exclusiveResources = matched.flatMap { EngineRegistry.strings(it.optJSONArray("exclusiveResources")) }.toSet()
                for (function in selected) {
                    val context = contexts.getValue(function)
                    sharedWrites.forEach { (key, value) -> context.updateSharedValue(key, value) }
                    // Captured objects remain readable for this execution even if consumed.
                    val capturedObjects = mutableMapOf<String,Any?>()
                    if(context.event!=null) capturedObjects.putAll(vanished)
                    fun commitCaptures(local: FunctionContext) {
                        local.applyWrites { name, value ->
                            assign(name, value)
                            if (name in variableTypes) {
                                val key = "self.vars.$name"
                                val resolved = resolve(userValues[name])
                                if(value is Map<*, *> && variableTypes[name]=="object" && (objectKinds[name]==null || objectKinds[name]=="any" || objectKinds[name]==value["source"])) capturedObjects[key]=value
                                else capturedObjects.remove(key)
                                sharedWrites[key] = resolved
                                local.updateValue(key, resolved ?: capturedObjects[key])
                            }
                        }
                    }
                    commitCaptures(context)
                    val actions = definitions.getValue(function).actions
                    // Passive state refresh is not a new interruption request. Keep its
                    // animation and matching thinking from replacing an unfinished reaction,
                    // but allow explicitly interrupting animation actions and non-presentation work.
                    val passive = stateScan || (refresh && function !in explicitEvents)
                    val preservePresentation = protectedPresentation && passive &&
                        actions.any { it.optString("type") == "animation.set" } &&
                        actions.none { it.optString("type") == "animation.set" && it.optBoolean("interrupt") }
                    for (action in actions) {
                        if (preservePresentation && registry.isPresentation(action.optString("type"))) continue
                        if (function in continuing && !registry.isPresentation(action.optString("type"))) continue
                        val resource = EngineRegistry.Catalog.resource(action)
                        if (resource != null && resource in exclusiveResources && resourceOwners[resource]?.let { it != function } == true) continue
                        val guard = action.optJSONObject("conditions")
                        val guarded = context.fork()
                        if (guard == null || ConditionEvaluator.matches(guard, guarded)) {
                            if (guard != null) { context.commit(guarded); commitCaptures(context) }
                            if (resource == "animation" && animationStarted && registry.appendAnimation != null) {
                                registry.appendAnimation?.invoke(EngineRegistry.animationModes(action, context), action.optBoolean("interrupt"), action.optBoolean("avoidCurrent"))
                            } else if (resource == "thinking" && thinkingStarted && registry.appendThinking != null) {
                                registry.appendThinking?.invoke(action)
                            } else {
                                registry.actions.getValue(action.getString("type")).execute(action, context)
                            }
                            if (resource == "animation") animationStarted = true
                            if (resource == "thinking") thinkingStarted = true
                            if (resource != null && resource in exclusiveResources) resourceOwners[resource] = function
                            if(action.optString("type") in setOf("variable.set","variable.clear")) {
                                capturedObjects.remove("self.vars."+action.optString("variable").removePrefix("self.vars."))
                            }
                            variableTypes.keys.forEach { name ->
                                val key = "self.vars.$name"
                                val value = resolve(userValues[name])
                                sharedWrites[key] = value
                                context.updateValue(key, value ?: capturedObjects[key])
                            }
                        }
                    }
                }
            }
        } finally {
            pending.clear()
            settingChain=null
            dispatching = false
        }
    }
}

/** Values belong to an object; dispatchers only bind their own capabilities. */
internal class RuntimeVariableStore {
    data class ObjectRef(val source: String, val identity: Any)
    val values = linkedMapOf<String, Any?>()
    val types = linkedMapOf<String, String>()
    val queries = linkedMapOf<String, EngineRegistry.QuerySource>()
}
