using System.Text.Json.Nodes;
using System.Text.Json;
using CakePet.Windows;
using CakePet.Windows.CursorRig;

namespace CakePet.Core;

public sealed record FoodPicture(string Path,float Scale,float Angle);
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
    readonly Dictionary<string,FoodPicture> pictures=new();
    public FoodPicture? Picture(string key)=>pictures.GetValueOrDefault(key);
    public RolePackage(JsonElement root)
    {
        Appearance=CatTemplates.Upgrade(root.GetProperty("appearance").Clone());
        var wardrobe=root.TryGetProperty("wardrobe",out var closet)&&closet.ValueKind==JsonValueKind.Array?
            JsonNode.Parse(closet.GetRawText())!.AsArray():null;
        if(root.TryGetProperty("foodImages",out var images)&&images.ValueKind==JsonValueKind.Array)
            foreach(var image in images.EnumerateArray())
            {
                if(image.ValueKind!=JsonValueKind.Object)continue;
                string Text(string k)=>image.TryGetProperty(k,out var x)&&x.ValueKind==JsonValueKind.String?x.GetString()!:"";
                float N(string k,float fallback)=>image.TryGetProperty(k,out var x)&&x.ValueKind==JsonValueKind.Number&&
                    x.TryGetSingle(out var n)&&float.IsFinite(n)?n:fallback;
                var path=Text("res");
                if(Text("id").StartsWith("custom-",StringComparison.Ordinal)&&path.Length>0&&path[0] is not ('@' or '#'))
                    pictures.TryAdd(Text("id"),new(path,Math.Clamp(N("scale",1),.4f,1.5f),Math.Clamp(N("angle",0),-180,180)));
            }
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
                if(Appearance.ValueKind==JsonValueKind.Object&&Appearance.TryGetProperty("skeletonEnabled",out var enabled)&&
                    enabled.ValueKind==JsonValueKind.False&&(m.TryGetProperty("motion",out _)||m.TryGetProperty("keyframes",out _)))continue;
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
                        int delay=120,maximum=120;
                        if(f.TryGetProperty("delay",out var d)){
                            delay=(d.ValueKind==JsonValueKind.Array?d[0]:d).GetInt32();
                            maximum=d.ValueKind==JsonValueKind.Array?d[1].GetInt32():delay;
                        }
                        var frame=new Frame(res,new(delay,maximum),0,0,-1,null,"bottom","none",pose);
                        if(SkeletalRigAsset.IsAsset(res)){
                            var model=Models[res];var data=model.GetProperty("poses").GetProperty(pose);
                            if(CatPose.IsCat(model)){
                                if(!keys.TryGetValue((res,pose),out var key))keys[(res,pose)]=key=CatPose.Read(data);
                                frame.Cat=key.SetTrack(m,f,Appearance,wardrobe).WithComic(ComicTrack.Read(m));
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
    // Query once per mode. Only deterministic, view-independent samples may be
    // shared. Values are mirrored by RigTimeline in the Android player.
    public int Playback(string mode)
    {
        if(!Modes.TryGetValue(mode,out var clip))return 0;
        if(SkeletalMotion.FromResource(clip.Frames[0].Resource)!=null)return 5;
        if(clip.Frames.All(f=>f.Cat==null))return 1;
        if(clip.Frames.Any(f=>f.Cat?.Comic!=null))return 3;
        if(clip.Frames.Count==1&&clip.Frames[0].Cat?.Has("outing")==true)return 1;
        if(mode is "高兴-探头" or "摸头低落" or "摸头低落-探头" or "吸引落空" or "吸引落空-探头" ||
           clip.Frames.Any(f=>f.Cat is {} p&&(p.HasEyeCues||CatTemplates.NeedsClock(p.FrameLook,mode))))return 3;
        if(CatTemplates.NeedsClock(Appearance,mode) || clip.Frames.Any(f=>f.Cat is not {} k || k.Drive=="carry" || k.Hang>0))
            return 3;
        if(clip.Frames.Any(f=>f.Cat!.Eyes!=clip.Frames[0].Cat!.Eyes))return 3;
        if(clip.Frames.Any(f=>f.Cat!.Drive=="stride"))return 4;
        if(clip.Frames.Any(f=>!f.Cat!.Driven && f.Cat.Side*(1-f.Cat.Flat)*(1-f.Cat.Reach)*(1-f.Cat.Dizzy)>0))
            return 3;
        return clip.Frames.Count==1 || clip.Frames.All(f=>!f.Cat!.HasBody) ? 1 : 2;
    }

    // A reproducible sample must not depend on a previous viewer, clock or cache
    // hit. Keep the authored contact poses exactly, including eyes and tail.
    static CatPose SampleClip(Mode clip,Frame f,int age,int duration)
    {
        var key=f.Cat!;
        var stride=key.Drive=="stride";
        if(!stride && (f.Index==0 || age>=duration || !key.HasBody))
            return key.Timed(f.Mode,0);
        var track=new CatTransition();
        long clock=1000;
        // Warm the locomotion springs across the loop seam. For other poses
        // only the preceding authored key contributes to the interpolation.
        for(int back=stride ? 3 : 1;back>0;back--){
            int i=(f.Index+3*clip.Frames.Count-back)%clip.Frames.Count;
            var previous=clip.Frames[i];
            if(previous.Cat is not {} pose)continue;
            int interval=(int)Math.Clamp(((long)previous.Delay.Min+previous.Delay.Max)/2,1,200);
            track.Sample(pose,f.Mode,interval,0,clock,true);
            if(stride)track.Sample(pose,f.Mode,interval,interval/2,clock+interval/2,true);
            if(stride)clock+=interval;
        }
        // Start the key before sampling its elapsed time, so the previous
        // key's dwell does not count as a step towards the new spring target.
        if(key.Driven)track.Sample(key,f.Mode,duration,0,clock,true);
        return track.Sample(key,f.Mode,duration,age,clock+age,true)!;
    }

    readonly Dictionary<long,CatTransition> players=new();
    public bool Render(long player,string mode,int index,int age,int duration,long now,double x,int facing,float flight,int side,bool overlay,bool child,bool sampled=false,Action<int,float[],float,float>? geometry=null,bool still=false,float gazeX=0,float gazeY=0)
    {
        if(!Modes.TryGetValue(mode,out var clip)||(uint)index>=clip.Frames.Count)return false;
        var f=clip.Frames[index];
        SkeletalRigAsset.Models=Models;
        if(f.Cat is {} key){
            if(sampled){
                CatSurface.Draw(SampleClip(clip,f,age,duration),Appearance,side,1,overlay,this);
                return true;
            }
            if(!players.TryGetValue(player,out var transition)){
                if(players.Count>=64)players.Remove(players.Keys.First());
                players[player]=transition=new();
            }
            var sample=CatTransition.ResolveFacing(this,key,mode,facing)!;
            var pose=transition.Sample(sample,mode,duration,age,now,true)!;
            if(sample!=key)pose=key.SampleEyes(pose,age,duration);
            // A paused editor shows the selected cue, even at the first instant of a smooth blink.
            if(still)pose=pose.WithEyes(pose.Eyes);
            pose=transition.Follow(pose,x,now,facing)!;
            if(flight>=0 && pose.Reach>.3f){
                var landing=Math.Clamp(1-flight/.14f,0,1);
                pose=pose.Flight(Math.Clamp(1-pose.Elapsed/215f,0,1)*(1-landing),landing);
            }
            if((gazeX!=0||gazeY!=0)&&!pose.Asleep&&!pose.HasEyeCues&&!pose.Has("outing")){
                var spec=pose.Eyes??new EyeExpression("auto","auto","auto",1,1,1,0,0,0,0,1,1,1);
                if(spec.Left is ("auto" or "normal" or "half")&&spec.Right is ("auto" or "normal" or "half")&&
                   spec.X==0&&spec.Y==0&&spec.RightSettings is not {X:not 0} and not {Y:not 0}){
                    var right=spec.RightSettings;
                    pose=pose.WithEyes(spec with{X=gazeX,Y=gazeY,RightSettings=right==null?null:right with{X=gazeX,Y=gazeY}},
                        pose.PreviousEyes,pose.EyeProgress);
                }
            }
            CatSurface.Draw(pose,Appearance,side,1,overlay,child?null:this,geometry:geometry);
        }else if(SkeletalMotion.FromResource(f.Resource) is {} motion){
            MotionPlayer.For(this).Render(f,side,1,overlay);
        }else if(SkeletalRigAsset.IsAsset(f.Resource)){
            SkeletalRigRenderer.Invalidate(f.Resource);
            SkeletalRigRenderer.Render(f.Resource,f.Pose,side,1,Style.Read(Appearance),Appearance);
        }else return false;
        return true;
    }
}
