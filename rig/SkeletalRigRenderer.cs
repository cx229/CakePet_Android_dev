using System.IO;
using CakePet.Windows.CursorRig;
using System.Text.Json;
using CakePet.Core;

namespace CakePet.Windows;

/// <summary>Independent procedural 3D-to-2D toon renderer for the skeletal character rig.</summary>
internal static class SkeletalRigRenderer
{
    private readonly record struct V(float X,float Y,float Z)
    {
        public static V Read(JsonElement e)=>new(e[0].GetSingle(),e[1].GetSingle(),e[2].GetSingle());
        public static V operator +(V a,V b)=>new(a.X+b.X,a.Y+b.Y,a.Z+b.Z);
        public static V operator -(V a,V b)=>new(a.X-b.X,a.Y-b.Y,a.Z-b.Z);
        public static V operator *(V a,float s)=>new(a.X*s,a.Y*s,a.Z*s);
        public static V Mix(V a,V b,float t)=>a*(1-t)+b*t;
        public V Unit { get { var n=MathF.Sqrt(X*X+Y*Y+Z*Z);return n<1e-6f?new V(1,0,0):this*(1/n); } }
    }
    private readonly record struct Rgb(byte R,byte G,byte B);
    private sealed record Bone(string From,string To,float Radius,float RadiusTo,string Part,float Depth,Rgb? Color);
    private sealed record Model(Dictionary<string,V> Joints,Bone[] Bones,float Yaw,float Focal,float Scale,float XScale,float Blend,float Outline,Rgb Fur,Rgb Light,Rgb Shade,Rgb Edge,Rgb Eye,Rgb Pupil,Rgb Glint,Rgb Ear,Rgb Nose,float EyeSize);
    private readonly record struct Segment(float Ax,float Ay,float Az,float Bx,float By,float Bz,float Ra,float Rb,float Depth,string Part,Rgb Color);
    private static readonly Dictionary<string,Model> Models=new(StringComparer.OrdinalIgnoreCase);
    private static readonly Dictionary<(string,string,int,int),byte[]> Cache=new();

    public static byte[] Render(string path,string? pose,int side,int facing, CursorRig.Style? appearance = null, JsonElement form = default)
    {
        pose=string.IsNullOrWhiteSpace(pose)?"idle":pose;
        var full=path;var key=(full,pose,side,facing);
        
        var root=CakePet.Core.SkeletalRigAsset.Model(full);var poseRoot=root.GetProperty("poses").GetProperty(pose);
        if (root.TryGetProperty("renderer", out var renderer) && renderer.ValueEquals("cursor-run/1"))
            return CursorRig.RunCycle.Render(poseRoot, side, facing, appearance);
        if(CatPose.IsCat(root))return CursorRig.CatSurface.Draw(CatPose.Read(poseRoot),form,side,facing);
        if (renderer.ValueKind==JsonValueKind.String && renderer.ValueEquals("baisu/1"))
            return CursorRig.BaiSuSkin.Draw(root,poseRoot,form,side,facing);
        var model=Load(full);
        var joints=new Dictionary<string,V>(model.Joints,StringComparer.Ordinal);
        if(poseRoot.TryGetProperty("joints",out var changed))foreach(var joint in changed.EnumerateObject())joints[joint.Name]=V.Read(joint.Value);
        float yaw=model.Yaw+(poseRoot.TryGetProperty("yaw",out var y)?y.GetSingle():0)+(facing<0?MathF.PI:0);
        var segments=BuildSegments(model,joints,yaw,side);
        var pixels=new byte[checked(side*side*4)];
        float blend=Math.Clamp(side*model.Scale*.010f,1.1f,4.2f),outline=Math.Clamp(side*model.Scale*model.Outline*.5f,1.4f,5.5f),aa=1.15f;
        for(int py=0;py<side;py++)for(int px=0;px<side;px++)
        {
            float d=1e6f,front=-1e6f,nx=0,ny=1;var surface=model.Fur;
            foreach(var seg in segments)
            {
                float vx=seg.Bx-seg.Ax,vy=seg.By-seg.Ay,den=MathF.Max(1e-4f,vx*vx+vy*vy);
                float t=Math.Clamp(((px-seg.Ax)*vx+(py-seg.Ay)*vy)/den,0,1);
                float cx=seg.Ax+vx*t,cy=seg.Ay+vy*t,dx=px-cx,dy=py-cy;
                float radius=seg.Ra+(seg.Rb-seg.Ra)*t,dist=MathF.Sqrt(dx*dx+dy*dy),sd=dist-radius;
                d=SmoothMin(d,sd,blend);
                float z=seg.Az+(seg.Bz-seg.Az)*t+MathF.Sqrt(MathF.Max(0,radius*radius-dist*dist));
                if(sd<1.0f&&z+seg.Depth>front){front=z+seg.Depth;nx=dist>1e-4f?dx/dist:0;ny=dist>1e-4f?dy/dist:1;surface=seg.Color;}
            }
            float silhouette=1-SmoothStep(-aa,aa,d);
            if(silhouette<=0)continue;
            float fill=1-SmoothStep(-aa,aa,d+outline),rim=Math.Clamp(silhouette-fill,0,1);
            float lit=Math.Clamp(.88f+.13f*MathF.Max(0,ny*.75f-nx*.18f),.76f,1.04f);
            var shade=Mix(surface,model.Light,Math.Clamp((lit-.82f)*.62f,0,.16f));
            float lower=Math.Clamp((py/(float)side-.48f)*.65f,0,.20f);shade=Mix(shade,model.Shade,lower);
            int i=(py*side+px)*4;
            float alpha=Math.Clamp(fill+rim,0,1);
            pixels[i]=Byte(model.Edge.B*rim+shade.B*fill);pixels[i+1]=Byte(model.Edge.G*rim+shade.G*fill);pixels[i+2]=Byte(model.Edge.R*rim+shade.R*fill);pixels[i+3]=Byte(alpha*255);
        }
        DrawFace(pixels,side,model,joints,yaw,facing);
        Graphics.Raster(pixels);return pixels;
    }

    private static long cachedBytes;
    private static byte[] SaveFrame((string,string,int,int) key, byte[] pixels)
    {
        if (Cache.Count >= 192 || cachedBytes + pixels.LongLength > 48L * 1024 * 1024)
        {
            Cache.Clear();
            cachedBytes = 0;
        }
        Cache[key] = pixels;
        cachedBytes += pixels.LongLength;
        return pixels;
    }

    private static List<Segment> BuildSegments(Model model,Dictionary<string,V> joints,float yaw,int side)
    {
        var result=new List<Segment>(48);
        foreach(var bone in model.Bones)
        {
            if(bone.Part=="tail")continue;
            AddSegment(result,model,joints[bone.From],joints[bone.To],bone.Radius,bone.RadiusTo,bone.Part,bone.Depth,bone.Color,yaw,side);
            if(bone.Part=="ear")
            {
                var a=V.Mix(joints[bone.From],joints[bone.To],.22f);var b=V.Mix(joints[bone.From],joints[bone.To],.82f);
                AddSegment(result,model,a,b,bone.Radius*.46f,bone.RadiusTo*.24f,"inner-ear",bone.Depth+.015f,model.Ear,yaw,side);
            }
        }
        if(joints.TryGetValue("tailRoot",out var a0)&&joints.TryGetValue("tailMid",out var a1)&&joints.TryGetValue("tailTip",out var a2))
        {
            const int n=16;
            for(int i=0;i<n;i++)
            {
                float t0=i/(float)n,t1=(i+1)/(float)n;
                var p0=TailPoint(a0,a1,a2,t0);var p1=TailPoint(a0,a1,a2,t1);
                float r0=.075f+(.030f-.075f)*t0,r1=.075f+(.030f-.075f)*t1;
                AddSegment(result,model,p0,p1,r0,r1,"tail",-.08f,null,yaw,side);
            }
        }
        return result;
    }
    private static V TailPoint(V a,V b,V c,float t)
    {
        static V Quad(V p,V q,V r,float u)=>V.Mix(V.Mix(p,q,u),V.Mix(q,r,u),u);
        if(t<=.5f){float q=t*2;return Quad(a,V.Mix(a,b,.55f),b,q);}
        else{float q=(t-.5f)*2;return Quad(b,V.Mix(b,c,.55f),c,q);}
    }
    private static void AddSegment(List<Segment> list,Model model,V a,V b,float ra,float rb,string part,float depth,Rgb? color,float yaw,int side)
    {
        var pa=Project(a,yaw,model,side);var pb=Project(b,yaw,model,side);
        float z=(pa.Z+pb.Z)*.5f;
        float scale=model.Scale*side*.5f*model.Focal/MathF.Max(.2f,model.Focal-z);
        list.Add(new(pa.X,pa.Y,pa.Z,pb.X,pb.Y,pb.Z,MathF.Max(1,ra*scale),MathF.Max(1,rb*scale),depth,part,color??(part=="inner-ear"?model.Ear:model.Fur)));
    }
    private static (float X,float Y,float Z) Project(V p,float yaw,Model model,int side)
    {
        float x=p.X*MathF.Cos(yaw)-p.Z*MathF.Sin(yaw),z=p.X*MathF.Sin(yaw)+p.Z*MathF.Cos(yaw);
        float perspective=model.Focal/MathF.Max(.2f,model.Focal-z);
        return(side*.45f+x*model.XScale*model.Scale*side*.5f*perspective,side*.52f-p.Y*model.Scale*side*.5f*perspective,z);
    }
    private static void DrawFace(byte[] pixels,int side,Model model,Dictionary<string,V> joints,float yaw,int facing)
    {
        if(!joints.TryGetValue("head",out var head))return;
        float radius=model.Bones.FirstOrDefault(b=>b.Part=="head")?.Radius??.30f;
        // CakePet's original side-view sprites keep both eyes visible toward the viewer.
        // Place the pair in screen space so yaw and depth do not hide the far eye.
        var center=Project(head,yaw,model,side);
        float perspective=model.Focal/MathF.Max(.2f,model.Focal-center.Z);
        float r=radius*model.Scale*side*.5f*perspective;
        float eyeX=Math.Clamp(r*.34f,3,side*.07f),eyeY=center.Y-r*.035f;
        float rx=Math.Clamp(r*.205f,3,side*.055f),ry=Math.Clamp(r*.285f,4,side*.075f);
        foreach(float sign in new[]{-1f,1f})
        {
            float ex=center.X+eyeX*sign;
            // Dark contour, a slim white rim, then the large black oval seen in the GIF.
            DrawEllipse(pixels,side,ex,eyeY,rx+1.8f,ry+1.8f,model.Edge,1);
            DrawEllipse(pixels,side,ex,eyeY,rx+.4f,ry+.4f,model.Glint,1);
            DrawEllipse(pixels,side,ex,eyeY,rx,ry,model.Pupil,1);
            DrawEllipse(pixels,side,ex-rx*.24f,eyeY-ry*.29f,Math.Max(1.4f,rx*.22f),Math.Max(1.6f,ry*.17f),model.Glint,1);
        }
    }
    private static void DrawEllipse(byte[] pixels,int side,float cx,float cy,float rx,float ry,Rgb color,float alpha)
    {
        int l=Math.Clamp((int)(cx-rx-1),0,side-1),r=Math.Clamp((int)(cx+rx+1),0,side-1),t=Math.Clamp((int)(cy-ry-1),0,side-1),b=Math.Clamp((int)(cy+ry+1),0,side-1);
        for(int y=t;y<=b;y++)for(int x=l;x<=r;x++)
        {
            float q=MathF.Sqrt(((x-cx)/MathF.Max(.1f,rx))*((x-cx)/MathF.Max(.1f,rx))+((y-cy)/MathF.Max(.1f,ry))*((y-cy)/MathF.Max(.1f,ry)));
            float a=(1-SmoothStep(.92f,1.04f,q))*alpha;if(a<=0)continue;Over(pixels,(y*side+x)*4,color,a);
        }
    }
    private static void DrawStroke(byte[] pixels,int side,float ax,float ay,float bx,float by,float radius,Rgb color)
    {
        float dx=bx-ax,dy=by-ay,den=MathF.Max(.001f,dx*dx+dy*dy);
        int l=Math.Clamp((int)(MathF.Min(ax,bx)-radius-1),0,side-1),r=Math.Clamp((int)(MathF.Max(ax,bx)+radius+1),0,side-1),t=Math.Clamp((int)(MathF.Min(ay,by)-radius-1),0,side-1),b=Math.Clamp((int)(MathF.Max(ay,by)+radius+1),0,side-1);
        for(int y=t;y<=b;y++)for(int x=l;x<=r;x++){float q=Math.Clamp(((x-ax)*dx+(y-ay)*dy)/den,0,1),d=MathF.Sqrt((x-ax-q*dx)*(x-ax-q*dx)+(y-ay-q*dy)*(y-ay-q*dy));float a=1-SmoothStep(radius-.5f,radius+.7f,d);if(a>0)Over(pixels,(y*side+x)*4,color,a);}
    }
    private static void Over(byte[] p,int i,Rgb c,float a)
    {
        float old=p[i+3]/255f,remain=1-a;
        p[i]=Byte(c.B*a+p[i]*remain);p[i+1]=Byte(c.G*a+p[i+1]*remain);p[i+2]=Byte(c.R*a+p[i+2]*remain);p[i+3]=Byte((a+old*remain)*255);
    }
    private static Model Load(string path)
    {
        if(Models.TryGetValue(path,out var found))return found;
        var root=SkeletalRigAsset.Model(path);
        var joints=root.GetProperty("joints").EnumerateObject().ToDictionary(x=>x.Name,x=>V.Read(x.Value),StringComparer.Ordinal);
        var bones=root.GetProperty("bones").EnumerateArray().Select(x=>new Bone(x.GetProperty("from").GetString()!,x.GetProperty("to").GetString()!,x.GetProperty("radius").GetSingle(),x.TryGetProperty("radiusTo",out var rt)?rt.GetSingle():x.GetProperty("radius").GetSingle(),x.TryGetProperty("part",out var pt)?pt.GetString()??"body":"body",x.TryGetProperty("depth",out var d)?d.GetSingle():0,x.TryGetProperty("color",out var c)?ReadColor(c,new Rgb(250,249,246)):null)).ToArray();
        var pal=root.TryGetProperty("palette",out var palette)?palette:default;
        Rgb Read(string name,Rgb fallback)=>pal.ValueKind==JsonValueKind.Object&&pal.TryGetProperty(name,out var e)?ReadColor(e,fallback):fallback;
        var result=new Model(joints,bones,ReadFloat(root,"yaw",0),ReadFloat(root,"focalLength",3.4f),ReadFloat(root,"scale",.68f),ReadFloat(root,"horizontalScale",1f),ReadFloat(root,"blend",.035f),ReadFloat(root,"outlineWidth",.028f),Read("fur",new Rgb(249,248,244)),Read("light",new Rgb(255,254,250)),Read("shade",new Rgb(215,214,211)),Read("outline",new Rgb(82,78,78)),Read("eye",new Rgb(22,21,24)),Read("pupil",new Rgb(15,14,16)),Read("glint",new Rgb(255,255,255)),Read("ear",new Rgb(230,170,180)),Read("nose",new Rgb(175,115,124)),ReadFloat(pal,"eyeSize",1));
        return Models[path]=result;
    }
    private static float ReadFloat(JsonElement e,string key,float fallback)=>e.ValueKind==JsonValueKind.Object&&e.TryGetProperty(key,out var v)&&v.TryGetSingle(out var n)?n:fallback;
    private static Rgb ReadColor(JsonElement e,Rgb fallback)=>e.ValueKind==JsonValueKind.Array&&e.GetArrayLength()>=3?new Rgb((byte)Math.Clamp(e[0].GetInt32(),0,255),(byte)Math.Clamp(e[1].GetInt32(),0,255),(byte)Math.Clamp(e[2].GetInt32(),0,255)):fallback;
    private static float SmoothMin(float a,float b,float k){if(k<.01f)return Math.Min(a,b);float h=Math.Max(k-Math.Abs(a-b),0)/k;return Math.Min(a,b)-h*h*k*.25f;}
    private static float SmoothStep(float a,float b,float x){float t=Math.Clamp((x-a)/(b-a),0,1);return t*t*(3-2*t);}
    private static byte Byte(float x)=>(byte)Math.Clamp((int)MathF.Round(x),0,255);
    private static Rgb Mix(Rgb a,Rgb b,float t)=>new(Byte(a.R+(b.R-a.R)*t),Byte(a.G+(b.G-a.G)*t),Byte(a.B+(b.B-a.B)*t));
    public static void Invalidate(string path){var full=path;CakePet.Core.SkeletalRigAsset.Invalidate(full);Models.Remove(full);foreach(var key in Cache.Keys.Where(k=>string.Equals(k.Item1,full,StringComparison.OrdinalIgnoreCase)).ToArray())if(Cache.Remove(key,out var removed))cachedBytes-=removed.LongLength;}
}
