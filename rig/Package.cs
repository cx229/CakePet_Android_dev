using System.Text.Json;
using CakePet.Windows;
using CakePet.Windows.CursorRig;

namespace CakePet.Core;

public record Interval(int Min,int Max);
public sealed record Frame(string Resource,Interval Delay,int Dx,int Dy,int AnchorX,int? AnchorY,string Align,string Transform,string? Pose=null)
{
    public string Mode="";
    public int Index;
    public CatPose? Cat;
}
public record Mode(List<Frame> Frames);
public static class SkeletalRigAsset
{
    public static bool IsAsset(string path)=>path.EndsWith(".cp3d.json",StringComparison.OrdinalIgnoreCase);
    [ThreadStatic] public static Dictionary<string,JsonElement>? Models;
    public static JsonElement Model(string path)=>Models![path];
    public static bool Validate(JsonElement root)
    {
        if (root.ValueKind != JsonValueKind.Object || root.GetProperty("format").GetString() != "cakepet.skeletal/1") return false;
        var joints = root.GetProperty("joints");
        var bones = root.GetProperty("bones");
        var poses = root.GetProperty("poses");
        if (joints.ValueKind != JsonValueKind.Object || joints.EnumerateObject().Count() < 2 || bones.ValueKind != JsonValueKind.Array || bones.GetArrayLength() == 0 || poses.ValueKind != JsonValueKind.Object || poses.EnumerateObject().Count() == 0) return false;
        foreach (var joint in joints.EnumerateObject()) if (!Vector3(joint.Value)) return false;
        foreach (var bone in bones.EnumerateArray())
        {
            if (!bone.TryGetProperty("from", out var from) || !joints.TryGetProperty(from.GetString() ?? "", out _) || !bone.TryGetProperty("to", out var to) || !joints.TryGetProperty(to.GetString() ?? "", out _) || !bone.TryGetProperty("radius", out var radius) || !radius.TryGetSingle(out var r) || r <= 0) return false;
        }
        foreach (var pose in poses.EnumerateObject())
        {
            if(CatPose.IsCat(root)&&pose.Value.TryGetProperty("scene",out var scene)&&scene.ValueKind==JsonValueKind.True)continue;
            var values = pose.Value.GetProperty("joints");
            if (values.ValueKind != JsonValueKind.Object) return false;
            foreach (var joint in values.EnumerateObject()) if (!joints.TryGetProperty(joint.Name, out _) || !Vector3(joint.Value)) return false;
        }
        return !CatPose.IsCat(root)||CatPose.Validate(root);
    }

    private static bool Vector3(JsonElement value) => value.ValueKind == JsonValueKind.Array && value.GetArrayLength() == 3 && value.EnumerateArray().All(x => x.TryGetSingle(out var n) && float.IsFinite(n));
}
public sealed class RolePackage
{
    public JsonElement Appearance;
    public Dictionary<string,Mode> Modes=new();
    public Dictionary<string,JsonElement> Models=new();
    public CatPose? CatAt(Frame f)=>f.Cat;
    public string ResolveAsset(string name)=>name;
    public bool HasCatAttachments=>CatTemplates.HasAttachments(Appearance);
    public RolePackage(JsonElement root)
    {
        Appearance=CatTemplates.Upgrade(root.GetProperty("appearance").Clone());
        foreach(var model in root.GetProperty("rigs").EnumerateObject())
        {
            try{
                var rig=model.Value;
                if(rig.GetProperty("bones").GetArrayLength()<=256&&SkeletalRigAsset.Validate(rig))
                    Models[model.Name]=rig.Clone();
            }catch(Exception){ /* Invalid optional rigs cannot disable other clips. */ }
        }
        var keys=new Dictionary<(string,string),CatPose>();
        foreach(var item in root.GetProperty("modes").EnumerateObject())
        {
            try{
                var m=item.Value;
                var name=item.Name;
                var frames=new List<Frame>();
                if(m.TryGetProperty("motion",out var motion)&&SkeletalMotion.Find(motion.GetString()) is {} clip)
                    frames.AddRange(clip.Frames(0,0));
                else{
                    bool rigged=m.TryGetProperty("keyframes",out var list);
                    if(!rigged)list=m.GetProperty("frames");
                    foreach(var f in list.EnumerateArray())
                    {
                        string res=(rigged?m.GetProperty("rig"):f.GetProperty("res")).GetString()!;
                        if(rigged && !SkeletalRigAsset.IsAsset(res)) throw new InvalidDataException();
                        string pose=f.TryGetProperty("pose",out var p)?p.GetString()??"idle":"idle";
                        int delay=120;
                        if(f.TryGetProperty("delay",out var d))delay=(d.ValueKind==JsonValueKind.Array?d[0]:d).GetInt32();
                        var frame=new Frame(res,new(delay,delay),0,0,-1,null,"bottom","none",pose);
                        if(SkeletalRigAsset.IsAsset(res)){
                            var model=Models[res];var data=model.GetProperty("poses").GetProperty(pose);
                            if(CatPose.IsCat(model)){
                                if(!keys.TryGetValue((res,pose),out var key))keys[(res,pose)]=key=CatPose.Read(data);
                                frame.Cat=key;
                            }
                        }
                        frames.Add(frame);
                    }
                }
                if(frames.Count==0)continue;
                for(int i=0;i<frames.Count;i++){frames[i].Index=i;frames[i].Mode=name;}
                Modes[name]=new(frames);
            }catch(Exception){ /* Skip the entire broken clip; never shift frame indices. */ }
        }
    }
    readonly Dictionary<long,CatTransition> players=new();
    public bool Render(long player,string mode,int index,int age,int duration,long now,double x,int facing,float flight,int side,bool overlay,bool child)
    {
        if(!Modes.TryGetValue(mode,out var clip)||(uint)index>=clip.Frames.Count)return false;
        var f=clip.Frames[index];
        SkeletalRigAsset.Models=Models;
        if(f.Cat is {} key){
            if(!players.TryGetValue(player,out var transition)){
                if(players.Count>=64)players.Remove(players.Keys.First());
                players[player]=transition=new();
            }
            var sample=CatTransition.ResolveFacing(this,key,mode,facing)!;
            var pose=transition.Sample(sample,mode,duration,age,now,true)!;
            pose=transition.Follow(pose,x,now,facing)!;
            if(flight>=0 && pose.Reach>.3f){
                var landing=Math.Clamp(1-flight/.14f,0,1);
                pose=pose.Flight(Math.Clamp(1-pose.Elapsed/215f,0,1)*(1-landing),landing);
            }
            CatSurface.Draw(pose,Appearance,side,1,overlay,child?null:this);
        }else if(SkeletalMotion.FromResource(f.Resource) is {} motion){
            MotionPlayer.For(this).Render(f,side,1,overlay);
        }else if(SkeletalRigAsset.IsAsset(f.Resource)){
            SkeletalRigRenderer.Invalidate(f.Resource);
            SkeletalRigRenderer.Render(f.Resource,f.Pose,side,1,Style.Read(Appearance),Appearance);
        }else return false;
        return true;
    }
}
