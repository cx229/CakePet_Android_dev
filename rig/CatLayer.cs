using System.Text.Json;
namespace CakePet.Core;

// Motion tracks may target a named mount or the whole canvas. Their phases
// are independent of the body and of other tracks in the same pose.
public readonly record struct CatLayer(string Kind,string Mount,float Phase,int Depth)
{
    public static CatLayer[] Parse(JsonElement p)
    {
        if(p.TryGetProperty("layers",out var layers))
        {
            if(layers.GetArrayLength()>32)throw new FormatException();
            return layers.EnumerateArray().Select(l=>{
                var kind=l.GetProperty("kind").GetString()??"";
                var mount=l.GetProperty("mount").GetString()??"";
                var phase=l.TryGetProperty("phase",out var t)?t.GetSingle():0;
                var z=l.TryGetProperty("z",out var depth)?depth.GetInt32():1;
                if(!float.IsFinite(phase)||phase<0||phase>1||kind.Length==0||
                    !Mounts.Contains(mount))throw new FormatException();
                return new CatLayer(kind,mount,phase,z);
            }).OrderBy(l=>l.Depth).ToArray();
        }
        // Earlier packages stored a single prop on the pose.
        var id=p.GetProperty("effect").GetString()??"";
        var time=p.GetProperty("phase").GetSingle();
        if(!float.IsFinite(time)||time<0||time>1)throw new FormatException();
        if(id=="out")return [new("box","场景",0,-1),new("shards","场景",0,1),new("caption","场景",0,2)];
        if(id=="")return [];
        return [new(id,id switch{
            "wait"=>"左耳","pat"=>"头顶","feed" or "catch"=>"嘴巴","joy" or "shake"=>"头",
            "roll"=>"重心",_=>"场景"},time,1)];
    }
    public static readonly string[] Mounts=["头顶","头","左耳","右耳","嘴巴","脖子","左前爪","右前爪","尾尖","重心","场景","背部"];
    internal static CatLayer[] Blend(CatLayer[] a,CatLayer[] b,float u)
    {
        if(b.Length==0||a.Length==0)return b;
        var result=(CatLayer[])b.Clone();
        for(int i=0;i<b.Length;i++)
        {
            var target=b[i];
            var prev=Array.Find(a,x=>x.Kind==target.Kind&&x.Mount==target.Mount&&x.Depth==target.Depth);
            if(prev.Kind==null)continue;
            float delta=target.Phase-prev.Phase;
            if(delta<-.5f && target.Kind is "wait" or "wind" or "roll")delta++;
            float phase=prev.Phase+u*delta;
            result[i]=target with{Phase=phase>1?phase-1:phase};
        }
        return result;
    }
}
