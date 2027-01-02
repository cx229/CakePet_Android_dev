using System.Drawing;
using System.IO;
using System.Numerics;
using System.Runtime.InteropServices;
using System.Text.Json;
using CakePet.Core;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // Rest poses author the ear bases independently of the muzzle. Keep the
    // ordinary head coordinate system, but register its brow on that ear line.
    private Matrix3x2 CrownFrame()
    {
        if(!pose.CurledUp&&pose.RestStyle!="loaf")return bones[5];
        var a=bones[6].Translation;var b=bones[7].Translation;
        var x=Unit(b-a)*MathF.Sqrt(MathF.Abs(bones[5].GetDeterminant()));
        var y=new Vector2(-x.Y,x.X);
        var origin=(a+b)*.5f+y*(pose.RestStyle=="deepCoil"?57:100);
        return new(x.X,x.Y,y.X,y.Y,origin.X,origin.Y);
    }
    private PointF Crown(float x,float y)=>P(Vector2.Transform(new Vector2(x,y),CrownFrame()));

    private bool BackVisible=>pose.FoldedRest||pose.Reclining||pose.LongStretch||
        pose.IsProneNap||pose.RestStyle is "sprawl" or "prone";
    private Matrix3x2 BackFrame()
    {
        if(!BackVisible)return bones[2];
        var spine=bones[2].Translation;
        var x=Unit(bones[3].Translation-bones[1].Translation);
        return new(x.X,x.Y,-x.Y,x.X,spine.X,spine.Y);
    }
    private Matrix3x2 Mount(string name)=>name switch
    {
        "头顶"=>Matrix3x2.CreateTranslation(0,-153)*CrownFrame(),
        "头"=>bones[5],"左耳"=>bones[6],"右耳"=>bones[7],
        "嘴巴"=>bones[10],"脖子"=>Collar(),"左前爪"=>bones[13],
        "右前爪"=>bones[16],"尾尖"=>bones[29],"重心"=>bones[0],"背部"=>BackFrame(),
        _=>Matrix3x2.CreateTranslation(500,500)
    };

    private Matrix3x2 Collar()
    {
        // The neck joint sits inside the head. Project the fastening point onto
        // the lower cheek and move it towards the shoulder in a profile view.
        float side=Math.Clamp(pose.Side+.82f*pose.Peek,0,1);
        // The fastening stays beneath the jaw, with a shorter drop on the ground.
        var underJaw=At(5,-103*side,172-12*side-61*pose.Flat-20*pose.Hang);
        var sternum=At(4,0,105);
        var position=Mix(underJaw,sternum,.26f*side*(1-pose.Flat));
        var mount=bones[4];
        float tilt=MathF.Atan2(mount.M12,mount.M11);
        mount*=Matrix3x2.CreateRotation(pose.CollarSwing*MathF.PI/180-tilt*pose.Hang);
        mount.Translation=V(position);
        return mount;
    }

    // Negative depth sits behind the body, zero between body and head,
    // positive depth in front. Scene-only clips never inherit wearables.
    private void Layers(JsonElement form,RolePackage? pack,int plane)
    {
        foreach(var layer in pose.Layers)
            if(Math.Sign(layer.Depth)==plane)DrawLayer(layer);
        if(pack==null||!CatTemplates.HasAttachments(form))return;
        int count=0;
        foreach(var item in form.GetProperty("attachments").EnumerateArray())
        {
            if(++count>24)break;
            if(item.ValueKind!=JsonValueKind.Object)continue;
            string Text(string key,string fallback="")=>item.TryGetProperty(key,out var field)&&
                field.ValueKind==JsonValueKind.String?field.GetString()!:fallback;
            float Value(string key,float fallback=0)=>item.TryGetProperty(key,out var field)&&
                field.ValueKind==JsonValueKind.Number&&field.TryGetSingle(out float n)&&float.IsFinite(n)?n:fallback;
            // Leave explicit depths alone, including legacy attachments.
            string mount=Text("mount","头顶");
            int depth=Math.Sign(Value("z",mount switch {"背部"=>-1,"脖子"=>0,_=>1}));
            if(depth!=plane)continue;
            var scope=Text("mode");
            if(scope!=""&&scope!=pose.Mode)continue;
            if(!pose.HasBody&&(mount!="场景"||scope==""))continue;
            long elapsed=pose.Elapsed-(long)Math.Clamp(Value("start"),0,3600000);
            if(elapsed<0||Value("duration")>0&&elapsed>=Value("duration"))continue;
            var m=Mount(mount);
            if(item.TryGetProperty("follow",out var follow)&&follow.ValueKind==JsonValueKind.False)
                m=Matrix3x2.CreateTranslation(m.Translation);
            var state=g.Save();
            try
            {
                using var local=new Matrix(m.M11,m.M12,m.M21,m.M22,m.M31,m.M32);
                g.MultiplyTransform(local,MatrixOrder.Prepend);
                g.TranslateTransform(Math.Clamp(Value("x"),-1500,1500),Math.Clamp(Value("y"),-1500,1500));
                g.RotateTransform(Value("angle")%360);
                float width=Math.Clamp(Value("width",120),5,1500);
                float height=width;
                string clip=Text("clip");
                if(clip!=""&&pack.Modes.TryGetValue(clip,out var mode)&&mode.Frames.Count>0)
                {
                    // Read a clip without entering the function engine or recursively
                    // attaching the parent package's wearables to the child.
                    long length=0;
                    foreach(var frame in mode.Frames)length+=Math.Max(1,frame.Delay.Min);
                    long pos=(long)(elapsed*(double)Math.Clamp(Value("speed",100),10,300)/100)%length;
                    foreach(var frame in mode.Frames)
                    {
                        if((pos-=Math.Max(1,frame.Delay.Min))>=0)continue;
                        if(SkeletalRigAsset.IsAsset(frame.Resource))
                            DrawChild(pack,frame,width,form);
                        else height=DrawPicture(pack,frame.Resource,width,elapsed);
                        break;
                    }
                }
                else if(Text("res") is {Length:>0} res)height=DrawPicture(pack,res,width,elapsed);
                else if(Text("kind")=="bell")
                {
                    if(geometry!=null)
                    {
                        using var placement=g.Transform;
                        geometry(count-1,placement.Elements,width,width);
                    }
                    Bell(width);continue;
                }
                else continue;
                if(geometry!=null)
                {
                    using var placement=g.Transform;
                    geometry(count-1,placement.Elements,width,height);
                }
            }
            catch(Exception e) when(e is IOException or InvalidDataException or UnauthorizedAccessException or
                ArgumentException or ExternalException or OutOfMemoryException or NotSupportedException)
            {
                // An unavailable optional accessory must not hide the pet.
            }
            finally{g.Restore(state);}
        }
    }

    private void Bell(float width)
    {
        g.ScaleTransform(width/100,width/100);
        using var brass=new SolidBrush(Color.FromArgb(255,194,67));
        using var pen=Stroke(Color.FromArgb(55,37,29),7);
        g.FillEllipse(brass,-46,-46,92,92);
        g.DrawEllipse(pen,-46,-46,92,92);
        g.DrawLine(pen,-45,-13,45,-13);
        g.DrawLine(pen,0,12,0,43);
        g.FillEllipse(Brushes.SaddleBrown,-9,6,18,18);
        g.FillEllipse(Brushes.LemonChiffon,-27,-33,18,10);
    }

    private void DrawChild(RolePackage pack,Frame frame,float width,JsonElement form)
        =>g.Picture("#"+frame.Mode,width,frame.Index,0,0,true);
    private float DrawPicture(RolePackage pack,string resource,float width,long elapsed)
        {g.Picture(resource,width,elapsed,0,0,true);return width;}
}
