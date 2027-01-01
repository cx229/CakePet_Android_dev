using System.Text.Json;
using System.Text.Json.Nodes;

namespace CakePet.Core;

// A cue belongs to an occurrence of a pose. Never mutate the shared rig.
public sealed record EyeExpression(string Left,string Right,string Transition,
    float Width,float Height,float Pupil,float X,float Y,float Curve,float Tilt,float Tears,float Shine,float Open)
{
    public EyeExpression? RightSettings {get;init;}
    public EyeExpression ForJoint(int joint)=>joint==9?RightSettings??this:this;
    public static readonly string[] Types=["auto","normal","half","closed","smile","sad","squeeze","spiral",
        "angry","round","cross","goofy","tears","dot","wink","heart","star","up","down","left","right"];
    public static EyeExpression? Read(JsonElement element)
    {
        if(element.ValueKind!=JsonValueKind.Object)return null;
        if(element.TryGetProperty("leftValues",out _)||element.TryGetProperty("rightValues",out _)||element.TryGetProperty("independent",out _))
        {
            var values=AppearanceLayers.Eyes(JsonNode.Parse(element.GetRawText())!.AsObject());
            EyeExpression ReadSide(string side)
            {
                var flat=values[side+"Values"]?.DeepClone().AsObject()??new JsonObject();
                foreach(string key in new[]{"left","right","transition"})flat[key]=values[key]?.DeepClone();
                return Read(AppearanceLayers.Freeze(flat))!;
            }
            var l=ReadSide("left");var r=ReadSide("right");
            return l==r?l:l with{RightSettings=r};
        }
        string Text(string key,string fallback)=>element.TryGetProperty(key,out var value)&&value.ValueKind==JsonValueKind.String?value.GetString()!:fallback;
        float Number(string key,float min,float max,float initial=0)=>element.TryGetProperty(key,out var value)&&value.ValueKind==JsonValueKind.Number&&value.TryGetSingle(out var x)&&float.IsFinite(x)?Math.Clamp(x,min,max):initial;
        string Eye(string key,string fallback)=>Text(key,fallback) is {} name&&Types.Contains(name)?name:fallback;
        var left=Eye("left","auto");
        return new(left,Eye("right",left),Text("transition","auto"),Number("width",60,125,100)/100,
            Number("height",60,125,100)/100,Number("pupil",20,140,100)/100,Number("x",-32,32),
            Number("y",-36,36),Number("curve",-6,6),Number("tilt",-24,24),Number("tears",0,100,100)/100,
            Number("shine",0,150,100)/100,Number("open",0,100,100)/100);
    }
}

public sealed partial class CatPose
{
    public EyeExpression? Eyes {get;private set;}
    public EyeExpression? PreviousEyes {get;private set;}
    public float EyeProgress {get;private set;}=1;
    private (int At,EyeExpression Value)[] cues=[];
    public bool HasEyeCues=>cues.Length!=0;
    public CatPose WithEyes(EyeExpression? eyes,EyeExpression? previous=null,float progress=1)
    {
        if(eyes==Eyes&&previous==PreviousEyes&&progress==EyeProgress)return this;
        var copy=(CatPose)MemberwiseClone();
        copy.Eyes=eyes;copy.PreviousEyes=previous;copy.EyeProgress=progress;
        return copy;
    }
    public JsonElement FrameLook {get;private set;}
    internal CatPose SetTrack(JsonElement mode,JsonElement frame,JsonElement appearance,JsonArray? wardrobe)
    {
        var wide=AppearanceLayers.Child(mode,"look");
        var local=AppearanceLayers.Child(frame,"look");
        var global=AppearanceLayers.Child(appearance,"eyes");
        var group=AppearanceLayers.Child(mode,"eyes");
        var single=AppearanceLayers.Child(frame,"eyes");
        EyeExpression? Read(JsonObject? cue=null)=>global==null&&group==null&&single==null&&cue==null?null:
            EyeExpression.Read(AppearanceLayers.Freeze(AppearanceLayers.Eyes(global,group,single,cue)));
        var eyes=Read();
        var points=new List<(int At,EyeExpression Value)>();
        if(frame.TryGetProperty("eyeCues",out var list)&&list.ValueKind==JsonValueKind.Array)
            foreach(var item in list.EnumerateArray().Take(99))
                if(item.ValueKind==JsonValueKind.Object&&item.TryGetProperty("at",out var at)&&at.ValueKind==JsonValueKind.Number&&
                    at.TryGetInt32(out int t)&&t is >0 and <100&&AppearanceLayers.Child(item,"eyes") is {} node&&Read(node) is {} cue)points.Add((t,cue));
        if(eyes==null&&points.Count==0&&wide==null&&local==null)return this;
        var copy=(CatPose)MemberwiseClone();
        if((wide!=null||local!=null)&&appearance.ValueKind==JsonValueKind.Object)
            copy.FrameLook=AppearanceLayers.Freeze(AppearanceLayers.Resolve(JsonNode.Parse(appearance.GetRawText())!.AsObject(),wardrobe,wide,local));
        copy.Eyes=eyes;copy.cues=points.OrderBy(x=>x.At).ToArray();
        return copy;
    }
    public CatPose SampleEyes(CatPose body,long age,int duration,EyeExpression? previous=null)
    {
        if(!body.FrameLook.Equals(FrameLook))
        {
            body=(CatPose)body.MemberwiseClone();
            body.FrameLook=FrameLook;
        }
        var now=Eyes;float start=0;
        foreach(var point in cues)
        {
            float time=point.At*.01f*duration;
            if(age<time)break;
            previous=now;now=point.Value;start=time;
        }
        if(now==null||now.Transition=="cut"||previous==now)return body.WithEyes(now);
        float fraction=Math.Clamp((age-start)/Math.Max(1,Math.Min(85,(duration-start)*.45f)),0,1);
        return body.WithEyes(now,previous,fraction*fraction*(3-2*fraction));
    }
}
