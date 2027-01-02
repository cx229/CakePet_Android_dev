using System.Text.Json;
using System.Text.Json.Nodes;

namespace CakePet.Core;

// A look override is a sparse patch on a mode or a key occurrence, never on a rig pose.
public static class AppearanceLayers
{
    public static readonly string[] EyeNumbers=["width","height","open","curve","tilt","pupil","x","y","tears","shine"];
    public static JsonObject? Layer(JsonObject? owner)=>owner?["look"] as JsonObject;
    public static JsonObject Ensure(JsonObject owner,string key)=>(owner[key]??=new JsonObject()).AsObject();
    public static JsonObject? Child(JsonElement owner,string key)=>
        owner.ValueKind==JsonValueKind.Object&&owner.TryGetProperty(key,out var e)&&e.ValueKind==JsonValueKind.Object
        ?JsonNode.Parse(e.GetRawText())!.AsObject():null;
    public static JsonElement Freeze(JsonObject obj)
    {
        using var json=JsonDocument.Parse(obj.ToJsonString());
        return json.RootElement.Clone();
    }
    public static JsonObject Resolve(JsonObject basis,JsonArray? wardrobe,params JsonObject?[] layers)
    {
        var form=basis.DeepClone().AsObject();
        foreach(var patch in layers)
        {
            if(patch==null)continue;
            foreach(var (key,v) in patch)
            {
                if(key is "wear" or "attachments" or "model" or "still" or "skeletonEnabled" or "skinName" or "eyes")continue;
                if(v==null)form.Remove(key);else form[key]=v.DeepClone();
            }
            if(patch["wear"] is not JsonObject changes)continue;
            var items=(form["attachments"]??=new JsonArray()).AsArray();
            foreach(var (id,value) in changes)
            {
                if(value is not JsonObject delta)continue;
                var found=items.OfType<JsonObject>().FirstOrDefault(a=>a["uid"]?.ToString()==id);
                if(found==null)
                {
                    var source=wardrobe?.OfType<JsonObject>().FirstOrDefault(a=>a["uid"]?.ToString()==id);
                    if(source==null)continue;
                    found=source.DeepClone().AsObject();found["hidden"]=true;items.Add((JsonNode)found);
                }
                foreach(var (field,val) in delta)
                    if(field is "hidden" or "x" or "y" or "angle" or "width" or "mount" or "follow" or "z" or "start" or "duration" or "speed" or "loop" or "opacity" or "mirror")
                        found[field]=val?.DeepClone();
            }
        }
        if(form["attachments"] is JsonArray all)
            for(int i=all.Count-1;i>=0;i--)
                if(all[i]?["hidden"]?.ToString()=="true")all.RemoveAt(i);
        return form;
    }

    // Legacy left-only values mean both eyes. New sparse one-sided edits are explicit.
    public static JsonObject Eyes(params JsonObject?[] layers)
    {
        var result=new JsonObject();
        foreach(var data in layers)
        {
            if(data==null)continue;
            if(data["transition"] is {} transition)result["transition"]=transition.DeepClone();
            foreach(string side in new[]{"left","right"})
            {
                var type=data[side];
                if(side=="right"&&type==null&&data["independent"]?.ToString()!="true")type=data["left"];
                if(type!=null)result[side]=type.DeepClone();
                foreach(var key in EyeNumbers)
                    if(((data[side+"Values"] as JsonObject)?[key]??data[key]) is {} n)
                        Ensure(result,side+"Values")[key]=n.DeepClone();
            }
        }
        result["left"]??="auto";result["right"]??="auto";
        return result;
    }
    public static void SetEye(JsonObject data,bool left,bool right,string field,JsonNode value)
    {
        if(data["independent"]==null&&data["right"]==null&&data["left"]!=null)data["right"]=data["left"]!.DeepClone();
        data["independent"]=true;
        if(field=="transition"){data[field]=value.DeepClone();return;}
        foreach(string side in new[]{"left","right"})
        {
            if(side=="left"?!left:!right)continue;
            if(field=="type")data[side]=value.DeepClone();
            else Ensure(data,side+"Values")[field]=value.DeepClone();
        }
    }
    public static void ClearEye(JsonObject data,bool left,bool right)
    {
        if(left&&right){data.Clear();return;}
        var keep=left?"right":"left";
        var saved=Eyes(data);
        if(data[keep]!=null||keep=="right"&&data["left"]!=null&&data["independent"]==null)
            data[keep]=saved[keep]!.DeepClone();
        if(saved[keep+"Values"]!=null)data[keep+"Values"]=saved[keep+"Values"]!.DeepClone();
        foreach(var key in EyeNumbers)data.Remove(key);
        data.Remove(left?"left":"right");data.Remove(left?"leftValues":"rightValues");
        data["independent"]=true;
        if(data[keep]==null&&data[keep+"Values"]==null)data.Clear();
    }
}
