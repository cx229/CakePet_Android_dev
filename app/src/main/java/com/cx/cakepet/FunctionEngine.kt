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
                                  val actions: List<JSONObject>, val probability: Any?, val continuation: JSONObject?, val keepCurrentReaction:Boolean=false)
    private var moodDefinition: JSONObject? = null
    private var paired = false
    internal fun canGreet() = paired && definitions["f_role_encounter"]?.actions?.any { it.optString("type")=="animation.set" }==true
    private fun moodChoice(action:JSONObject):JSONObject {
        val pools=moodDefinition?.optJSONArray("idlePools") ?: return action
        val value=(userValues["mood"] as? Number)?.toDouble() ?: return action
        val ids=action.optJSONArray("modes") ?: return action
        if((0 until ids.length()).none { ids.optString(it)=="静坐" })return action
        for(i in 0 until pools.length()) {
            val band=pools.optJSONObject(i) ?: continue
            if(value !in band.optDouble("from")..band.optDouble("to"))continue
            val choices=band.optJSONArray("modes") ?: continue
            if(choices.length()>0 && random.nextDouble()<.55)
                return JSONObject(action.toString()).put("modes",choices)
        }
        return action
    }
    private val definitions = linkedMapOf<String, Definition>()
    private val rules = mutableListOf<JSONObject>()
    private val activeConditions = mutableMapOf<String, Boolean>()
    // Conditions and actual resource ownership are independent. A losing or
    // temporarily blocked state must still be available at the next selection.
    private var presentationScene: Pair<Set<String>, List<String>>? = null
    private val animationOwners = linkedSetOf<String>()
    private val thinkingOwners = linkedSetOf<String>()
    private var restrictions: Set<String> = emptySet()
    internal fun isRestricted(action: String): Boolean = action in restrictions
    private val continuingEvents = linkedSetOf<String>()
    private var freshReaction=false
    private var reactionOwner:String?=null
    private var reactionSerial:Long?=null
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
        if (valid) userValues[name] = if(name=="mood" && candidate is Number && moodDefinition?.has("idlePools")==true)
            candidate.toDouble().let { value->
                val low=moodDefinition?.optDouble("min",-10.0)?:-10.0
                val high=moodDefinition?.optDouble("max",10.0)?:10.0
                if(low<=high)value.coerceIn(low,high) else value
            } else candidate
    }
    private fun resolve(value: Any?): Any? =
        if (value is RuntimeVariableStore.ObjectRef) (registry.queries[value.source] ?: variableStore.queries[value.source])?.read()?.firstOrNull { it["object"] === value.identity }
        else value
    private data class Dispatch(val event: String, val payload: Map<String, Any?>, val onlyFunction: String?, val external: Definition? = null)
    private val pending = java.util.ArrayDeque<Dispatch>()
    private var dispatching = false
    private var settingChain: Any? = null

    fun reload(authoredRoot: JSONObject) {
        val root = CompoundConditions.expandedRoot(FunctionSwitches.runtime(authoredRoot))
        registry.variables.keys.removeAll { it.startsWith("self.params.") || it=="self.platform" }
        registry.userVariable("self.platform","运行平台") { "android" }
        val params=root.optJSONObject("_params") ?: Behavior130(root,JSONObject()).values
        for(k in params.ids())registry.userVariable("self.params.$k",root.obj("behavior").obj("parameters").obj(k).optString("name",k)){params.opt(k)}
        val previousTypes = variableTypes.toMap()
        val previousValues = userValues.toMap()
        val previousDefinitions = definitions.toMap()
        val previousActive = activeConditions.toMap()
        definitions.clear(); rules.clear(); activeConditions.clear()
        restrictions = emptySet()
        presentationScene=null
        continuingEvents.clear()
        freshReaction=false
        reactionOwner=null
        reactionSerial=null
        moodDefinition=root.optJSONObject("variables")?.optJSONObject("mood")
        paired=root.optJSONObject("functions")?.optJSONObject("f_role_encounter")?.optBoolean("pairGreeting")==true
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
                registry.userVariable("self.vars.$name", definition.optString("name").ifBlank { "未定义变量" }) { resolve(userValues[name]) }
            }
        }
        root.optJSONObject("functions")?.let { fs ->
            for (id in fs.keys().asSequence().sorted()) {
                val f = fs.optJSONObject(id) ?: continue
                if (f.optString("scope", "role") != scope || !FunctionSwitches.effective(root,f)) continue
                val condition = f.optJSONObject("conditions") ?: continue
                val arr = f.optJSONArray("actions") ?: continue
                if (!ConditionEvaluator.valid(condition,registry)) {
                    android.util.Log.w("FunctionEngine","Unsupported function condition: $id")
                    continue
                }
                val actions=ActionTree.runtimeActions(arr,{ action,_ ->
                    registry.supportsAction(action) &&
                        (action.optString("type") !in setOf("variable.set","variable.clear") ||
                            action.optString("variable").removePrefix("self.vars.") in registeredVariables)
                },{ guard,locals -> ConditionEvaluator.valid(guard,registry,locals) },
                    ConditionEvaluator.queryOutputs(condition))
                if(actions.isEmpty()) continue
                definitions[id] = Definition(id, condition, actions, f.opt("probability") ?: 1.0, f.optJSONObject("continuation")?.takeIf { ConditionEvaluator.valid(it, registry) },
                    f.optBoolean("keepCurrentReaction"))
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

    // Read the same registered values that the condition evaluator uses. Never dispatch
    // an event, commit captures, or initialize a variable just to display debug data.
    internal fun debugVariables(includeSystem: Boolean = true): List<PetDebugVariable> =
        registry.variables.mapNotNull { (id, variable) ->
            val custom = id.startsWith("self.vars.")
            if (!custom && !includeSystem) return@mapNotNull null
            val definition = EngineRegistry.Catalog.variableDefinitions[id]
            val name = if (custom) variable.name else definition?.let(EngineRegistry.Catalog::variableName) ?: variable.name
            val category = if (custom) "自定义变量" else definition?.let { EngineRegistry.Catalog.variableGroup(it,scope) } ?: "其他"
            val value = runCatching { PetDebugVariable.format(id,variable.read()) }.getOrDefault("无法读取")
            PetDebugVariable(id,name,category,value,custom)
        }

    /** Run an externally authored action tree on this object using its own registry, variables and event queue. */
    internal fun executeActions(event: String, payload: Map<String, Any?>, actions: org.json.JSONArray, sameMaterial: Boolean) {
        if (event !in registry.events) return
        val compiled = ActionTree.runtimeActions(actions, { action, _ ->
            val type = action.optString("type")
            registry.supportsAction(action) &&
                (type !in setOf("variable.set", "variable.clear") ||
                    (sameMaterial && action.optString("variable").removePrefix("self.vars.") in registeredVariables)) &&
                (sameMaterial || ((type != "thinking.set" || action.optString("policy") == "off") && !containsPrivateReference(action)))
        }, { guard, locals ->
            (sameMaterial || !containsPrivateReference(guard)) && ConditionEvaluator.valid(guard, registry, locals)
        })
        if (compiled.isEmpty()) return
        enqueue(event, payload, null, Definition("@external", JSONObject().put("event", event), compiled, 1.0, null))
    }

    private fun containsPrivateReference(value: Any?): Boolean = when (value) {
        is JSONObject -> value.keys().asSequence().any { key -> containsPrivateReference(value.opt(key)) }
        is org.json.JSONArray -> EngineRegistry.items(value).any(::containsPrivateReference)
        is String -> value.contains("self.vars.")
        else -> false
    }

    fun dispatch(event: String, payload: Map<String, Any?> = emptyMap(), onlyFunction: String? = null) =
        enqueue(event, payload, onlyFunction, null)

    private fun enqueue(event: String, payload: Map<String, Any?>, onlyFunction: String?, external: Definition?) {
        require(event in registry.events) { "Unregistered event: $event" }
        val inherited = if (settingChain!=null && "_settingChain" !in payload) payload + ("_settingChain" to settingChain) else payload
        pending.addLast(Dispatch(event, inherited.toMap(), onlyFunction, external))
        if (dispatching) return
        dispatching = true
        try {
            var budget = 128
            while (pending.isNotEmpty() && budget-- > 0) {
                val (id, data, requestedFunction, externalDefinition) = pending.removeFirst()
                val dispatchDefinitions = if (externalDefinition == null) definitions else mapOf(externalDefinition.id to externalDefinition)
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
                val protectNewReaction=protectedPresentation && freshReaction && policy!="selection"
                if(stateScan || policy=="selection") freshReaction=false
                val rising = linkedSetOf<String>()
                val candidates = linkedSetOf<String>()
                val animationCandidates = linkedSetOf<String>()
                val thinkingCandidates = linkedSetOf<String>()
                val presentationGuards = mutableListOf<String>()
                for (definition in dispatchDefinitions.values) {
                    val fid=definition.id
                    if(id=="role.nearEntered" && data.containsKey("pairedGreeting")!=(paired && fid=="f_role_encounter"))continue
                    if (requestedFunction!=null && fid!=requestedFunction) continue
                    val local=ctx.fork()
                    val stateLocal=stateContext.fork()
                    val condition=ConditionEvaluator.matches(definition.conditions,local)
                    val state=ConditionEvaluator.matches(definition.conditions,stateLocal)
                    val explicit=condition && local.matchedEvent
                    if(explicit) explicitEvents.add(fid)
                    if(state) {
                        if(activeConditions[fid]!=true) rising.add(fid)
                    }
                    if(stateScan || refresh) activeConditions[fid]=state
                    val guard=definition.continuation
                    val continuation=guard!=null && fid in continuingEvents && ConditionEvaluator.matches(guard,stateContext.fork())
                    if(!continuation && guard!=null && !explicit) continuingEvents.remove(fid)
                    if(continuation && !explicit && !state) continuing.add(fid)
                    contexts[fid]=if(explicit) local else if(state) stateLocal else if(continuation) stateContext.fork() else local
                    if(state || continuation) {
                        val presentationContext=if(state) stateLocal else stateContext.fork()
                        // Inspect eligible presentation branches without executing actions or
                        // drawing random choices. Stable state scans do not replay entry effects.
                        fun inspect(action: JSONObject, local: FunctionContext, path: String, prechecked: Boolean = false) {
                            // State-owned restrictions participate in the existing state selection,
                            // but never take ownership of animation or thinking.
                            if(!ActionTree.isGroup(action) && !registry.isPresentation(action.optString("type")) &&
                                !registry.isRestriction(action.optString("type"))) return
                            val branch=if(prechecked) local else local.fork()
                            val guard=action.optJSONObject("conditions")
                            if(!prechecked && guard!=null && !ConditionEvaluator.matches(guard,branch)) return
                            if(ActionTree.isGroup(action)) {
                                val children=ActionTree.children(action)
                                when(action.optString("type")) {
                                    ActionTree.PRIORITY -> {
                                        for((index,child) in children.withIndex()) {
                                            if(ActionTree.isGroup(child) && ActionTree.children(child).isEmpty()) continue
                                            val next=branch.fork()
                                            if(child.optJSONObject("conditions")?.let { ConditionEvaluator.matches(it,next) } == false) continue
                                            inspect(child,next,"$path.$index",true)
                                            break
                                        }
                                    }
                                    else -> children.forEachIndexed { index,child -> inspect(child,branch,"$path.$index") }
                                }
                                return
                            }
                            val type=action.optString("type")
                            if(registry.isPresentation(type) || registry.isRestriction(type)) {
                                presentationGuards.add("$fid:$path:true")
                                candidates.add(fid)
                                if(type=="animation.set") animationCandidates.add(fid)
                                if(type=="thinking.set") thinkingCandidates.add(fid)
                            }
                        }
                        definition.actions.forEachIndexed { index, action -> inspect(action,presentationContext,index.toString()) }
                    }
                }
                val matched = if (externalDefinition != null) emptyList() else RuleEngine.effective(rules.filter { ConditionEvaluator.matches(it.getJSONObject("conditions"), ctx.fork()) })
                val scene=candidates.toSet() to (matched.map { it.toString() } + presentationGuards)
                val stateUpdate=stateScan || refresh
                val sceneChanged=stateUpdate && presentationScene!=scene
                if(stateUpdate) presentationScene=scene
                val selectPresentation=refresh || sceneChanged
                val competeWithStates=selectPresentation || (stateUpdate && (rising.isNotEmpty() || explicitEvents.isNotEmpty()))
                val eligible=dispatchDefinitions.values.filter { definition ->
                    val fid=definition.id
                    if(id=="role.nearEntered" && data.containsKey("pairedGreeting")!=(paired && fid=="f_role_encounter"))return@filter false
                    val context=contexts[fid] ?: return@filter false
                    val trigger=fid in explicitEvents ||
                        (stateUpdate && fid in rising) ||
                        (competeWithStates && fid in candidates)
                    trigger && random.nextDouble() < (context.number(definition.probability) ?: 0.0).coerceIn(0.0,1.0)
                }.map { it.id }
                val selected = RuleEngine.select(eligible, matched, random)
                // Only a full state selection can replace the active restrictions.
                // Instantaneous events and targeted menu actions do not own them.
                val updateRestrictions = stateUpdate && selectPresentation &&
                    externalDefinition == null && requestedFunction == null
                val nextRestrictions = linkedSetOf<String>()
                // Explicit animation priority is established by an actual successful
                // animation action, never by a speculative pre-action guard.
                // Expired state presentation is released even when no replacement exists.
                // Instantaneous event chains have no state owner and finish normally.
                val expiredAnimation=stateUpdate && animationOwners.any {
                    it !in animationCandidates || (selectPresentation && it !in selected)
                }
                val expiredThinking=stateUpdate && thinkingOwners.any {
                    it !in thinkingCandidates || (selectPresentation && it !in selected)
                }
                val sharedWrites = linkedMapOf<String, Any?>()
                val resourceOwners = linkedMapOf<String, String>()
                var animationStarted = false
                var explicitAnimationStarted = false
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
                    val actions = dispatchDefinitions.getValue(function).actions
                    val explicit=function in explicitEvents
                    val initialContinuation=explicit && dispatchDefinitions.getValue(function).continuation?.let {
                        ConditionEvaluator.matches(it,stateContext.fork())
                    }==true
                    val stateOwned=(!explicit && (activeConditions[function]==true || function in continuing)) || initialContinuation
                    // Only actual runtime reads are refreshed; function eligibility and rule
                    // selection remain fixed to the initial dispatch snapshot.
                    fun refreshActionValues(includeSystem: Boolean) {
                        if (includeSystem) registry.variables.forEach { (key, variable) ->
                            if (!key.startsWith("self.vars.")) context.updateValue(key, variable.read())
                        }
                        variableTypes.keys.forEach { name ->
                            val key = "self.vars.$name"
                            val value = resolve(userValues[name])
                            sharedWrites[key] = value
                            context.updateValue(key, value ?: capturedObjects[key])
                        }
                    }
                    var allowedInterrupt = false
                    if(explicit && dispatchDefinitions.getValue(function).continuation!=null) continuingEvents.add(function)
                    fun matchAction(action: JSONObject): FunctionContext? {
                        refreshActionValues(includeSystem = true)
                        val guarded=context.fork()
                        val guard=action.optJSONObject("conditions")
                        return if(guard==null || ConditionEvaluator.matches(guard,guarded)) guarded else null
                    }
                    fun executeNode(action: JSONObject, checked: FunctionContext? = null) {
                        val type=action.optString("type")
                        if(ActionTree.isGroup(action)) {
                            val children=ActionTree.children(action)
                            if(children.isEmpty()) return
                            if(!explicit && (function !in rising || function in continuing) &&
                                ActionTree.leaves(action.optJSONArray("actions")).none {
                                    registry.isPresentation(it.optString("type")) ||
                                        (updateRestrictions && registry.isRestriction(it.optString("type")))
                                }) return
                            val guarded=checked ?: matchAction(action) ?: return
                            context.commit(guarded); commitCaptures(context)
                            when(type) {
                                ActionTree.SEQUENCE -> children.forEach { executeNode(it) }
                                ActionTree.PRIORITY -> {
                                    for(child in children) {
                                        if(ActionTree.isGroup(child) && ActionTree.children(child).isEmpty()) continue
                                        val candidate=matchAction(child) ?: continue
                                        executeNode(child,candidate)
                                        break
                                    }
                                }
                                ActionTree.RANDOM -> {
                                    val eligible=children.mapNotNull { child ->
                                        if(ActionTree.isGroup(child) && ActionTree.children(child).isEmpty()) null
                                        else matchAction(child)?.let { child to it }
                                    }
                                    ActionTree.choose(eligible,random) { ActionTree.weight(it.first) }?.let { (child,candidate) -> executeNode(child,candidate) }
                                }
                            }
                            return
                        }
                        if(registry.isRestriction(type)) {
                            if(updateRestrictions && stateOwned && matchAction(action)!=null) nextRestrictions.add(type)
                            return
                        }
                        val presentation=registry.isPresentation(type)
                        // Ambient state selection must not steal an unfinished engine
                        // reaction. An explicit event/action may still take over.
                        if(type=="animation.set" && !explicit && registry.isEngineReactionActive?.invoke()==true) return
                        if(presentation && !explicit && (explicitAnimationStarted || protectNewReaction || (!selectPresentation && function !in rising))) return
                        // State animation refresh must not repeat entry effects.
                        if(!presentation && !explicit && (function !in rising || function in continuing)) return
                        val resource=EngineRegistry.Catalog.resource(action)
                        if(resource!=null && resource in exclusiveResources && resourceOwners[resource]?.let { it!=function }==true) return
                        val guarded=checked ?: matchAction(action) ?: return
                        val interrupt=type=="animation.set" && action.optBoolean("interrupt")
                        if(presentation && !explicit && protectedPresentation && !expiredAnimation && !allowedInterrupt && !interrupt) return
                        context.commit(guarded); commitCaptures(context)
                        // "interrupt" permits taking over a reaction; it does not
                        // turn a continuously satisfied state into a protected one-shot.
                        val basePlayback=if(stateOwned && type=="animation.set" && action.optBoolean("interrupt"))
                            JSONObject(action.toString()).put("interrupt",false) else action
                        val standby=function=="f001" && type=="animation.set" && !explicit
                        val idle=moodDefinition?.takeIf { standby && it.optJSONObject("idleRhythm")!=null && registry.playIdle!=null }
                        val playback=if(standby && idle==null) moodChoice(basePlayback) else basePlayback
                        val serial=registry.animationSerial?.invoke()
                        // An explicit reaction that actually runs replaces an earlier state selection.
                        val replaceStateAnimation = resource=="animation" && explicit && !explicitAnimationStarted && animationStarted
                        val queued=resource=="animation" && animationStarted && !replaceStateAnimation && registry.appendAnimation!=null
                        // A repeated gesture may update variables and timers while
                        // the already-running animation finishes its current pass.
                        val repeated=explicit && !animationStarted && type=="animation.set" &&
                            dispatchDefinitions.getValue(function).keepCurrentReaction &&
                            protectedPresentation && reactionOwner==function && serial!=null && serial==reactionSerial &&
                            EngineRegistry.animationModes(playback,context).singleOrNull()?.let { it==snapshot["self.animation"] }==true
                        val handledIdle=!queued && idle!=null && registry.playIdle?.invoke(
                            EngineRegistry.animationModes(playback,context),idle,(userValues["mood"] as? Number)?.toDouble()?:0.0)==true
                        if (queued) {
                            registry.appendAnimation?.invoke(EngineRegistry.animationModes(playback, context), playback.optBoolean("interrupt"), playback.optBoolean("avoidCurrent"))
                        } else if (resource == "thinking" && thinkingStarted && registry.appendThinking != null) {
                            registry.appendThinking?.invoke(action)
                        } else if (!handledIdle && !repeated) {
                            registry.actions.getValue(type).execute(playback, context)
                        }
                        if(resource=="animation" && (repeated || handledIdle || queued || serial==null || registry.animationSerial?.invoke()!=serial)) {
                            if(!animationStarted || replaceStateAnimation) animationOwners.clear()
                            if(stateOwned) animationOwners.add(function)
                            else if(explicit && registry.isPresentationProtected?.invoke()==true) {
                                freshReaction=true
                                reactionOwner=function
                                reactionSerial=registry.animationSerial?.invoke()
                            }
                            if (explicit) explicitAnimationStarted=true
                            if (interrupt) allowedInterrupt=true
                            animationStarted=true
                        }
                        if(resource=="thinking") {
                            if(!thinkingStarted) thinkingOwners.clear()
                            if(stateOwned) thinkingOwners.add(function)
                            thinkingStarted=true
                        }
                        if (resource != null && resource in exclusiveResources) resourceOwners[resource] = function
                        if(action.optString("type") in setOf("variable.set","variable.clear")) {
                            capturedObjects.remove("self.vars."+action.optString("variable").removePrefix("self.vars."))
                        }
                        refreshActionValues(includeSystem = false)
                    }
                    actions.forEach { executeNode(it) }
                }
                if(updateRestrictions) restrictions = nextRestrictions.toSet()
                if(expiredAnimation && !animationStarted) {
                    animationOwners.clear()
                    if(registry.isEngineReactionActive?.invoke()!=true) registry.releaseAnimation?.invoke()
                }
                if(expiredThinking && !thinkingStarted) {
                    thinkingOwners.clear()
                    registry.releaseThinking?.invoke()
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
