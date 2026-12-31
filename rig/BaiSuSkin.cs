using System.Drawing;


using System.IO;
using System.IO.Compression;
using System.Numerics;
using System.Text.Json;

namespace CakePet.Windows.CursorRig;

// Planar cutout rig. Poses hold local joint transforms and corrective vector
// contours for occlusions and shape changes. No raster fallback is required.
internal static class BaiSuSkin
{
    private static readonly string[] Names = ["躯干","头","左耳","右耳","左眼","右眼","左前爪","右前爪",
        "左后爪","右后爪","尾根","尾中","尾梢","尾尖","道具","特效"];

    private static Matrix3x2[] Solve(JsonElement root,JsonElement pose,JsonElement form,out int[] parents)
    {
        float Size(string name) => form.ValueKind==JsonValueKind.Object && form.TryGetProperty(name,out var value)
            && value.ValueKind==JsonValueKind.Number && value.TryGetSingle(out float n) && float.IsFinite(n)
            ? Math.Clamp(n,.65f,1.35f) : 1;
        var bones=root.GetProperty("bones");
        var joints=pose.GetProperty("joints");
        var world=new Matrix3x2[Names.Length];
        parents=new int[Names.Length];
        foreach(var bone in bones.EnumerateArray())
        {
            int from=Array.IndexOf(Names,bone.GetProperty("from").GetString());
            int to=Array.IndexOf(Names,bone.GetProperty("to").GetString());
            if(from<0 || to<=from)throw new InvalidDataException("白酥骨骼层级无效。");
            parents[to]=from;
        }
        for(int i=0;i<world.Length;i++)
        {
            var xyz=joints.GetProperty(Names[i]);
            float x=xyz[0].GetSingle(),y=xyz[1].GetSingle();
            float angle=xyz[2].GetSingle()*MathF.PI/180;
            if(i is 4 or 5)x*=Size("eyeSpacing");
            if(i is >=11 and <=13)x*=Size("tailLength");
            float scale=i switch
            {
                1=>Size("headSize"), 2 or 3=>Size("earSize"), 4 or 5=>Size("eyeSize"),
                >=6 and <=9=>Size("pawSize"), _=>1
            };
            var local=Matrix3x2.CreateScale(scale)*Matrix3x2.CreateRotation(angle)*Matrix3x2.CreateTranslation(x,y);
            world[i]=i==0?local:local*world[parents[i]];
        }
        return world;
    }

    // Little endian layers: rgb, contour count, then vertex count per contour.
    // Each vertex binds to two joints in their own coordinates (1/8 design unit).
    private static void Paint(Graphics g,JsonElement pose,Matrix3x2[] world)
    {
        using var source=new MemoryStream(pose.GetProperty("skin").GetBytesFromBase64());
        using var stream=new ZLibStream(source,CompressionMode.Decompress);
        using var data=new BinaryReader(stream);
        Vector2 Local(byte joint)
        {
            if(joint>=world.Length)throw new InvalidDataException();
            return Vector2.Transform(new Vector2(data.ReadInt16(),data.ReadInt16())*.125f,world[joint]);
        }
        int budget=65536;
        for(int layer=0;layer<32;layer++)
        {
            int b=stream.ReadByte();
            if(b<0)return;
            int green=data.ReadByte(),red=data.ReadByte();
            data.ReadByte();
            using var brush=new SolidBrush(Color.FromArgb(red,green,b));
            using var path=new GraphicsPath(FillMode.Alternate);
            int contours=data.ReadUInt16();
            for(int j=0;j<contours;j++)
            {
                int n=data.ReadUInt16();
                if(n<3 || (budget-=n)<0)throw new InvalidDataException("白酥蒙皮轮廓无效。");
                var p=new PointF[n];
                for(int i=0;i<n;i++)
                {
                    byte first=data.ReadByte(),second=data.ReadByte();
                    float mix=data.ReadByte()/255f;
                    var pos=Vector2.Lerp(Local(first),Local(second),mix);
                    p[i]=new PointF(pos.X,pos.Y);
                }
                path.AddPolygon(p);
            }
            g.FillPath(brush,path);
        }
        throw new InvalidDataException("白酥蒙皮层数超出限制。");
    }

    public static unsafe byte[] Draw(JsonElement root,JsonElement pose,JsonElement form,int side,int facing,bool overlay=false)
    {
        var world=Solve(root,pose,form,out var parents);
        var pixels=Array.Empty<byte>();
        fixed(byte* buffer=pixels)
        {
            using var g = new Graphics();
            float scale=side/1000f;
            using var matrix=new Matrix(facing<0?-scale:scale,0,0,scale,facing<0?side:0,0);
            g.Transform=matrix;
            Paint(g,pose,world);
            if(overlay)
            {
                using var link=new Pen(Color.FromArgb(205,0,139,191),6);
                using var dot=new SolidBrush(Color.FromArgb(255,104,52));
                var visible=pose.GetProperty("visible").EnumerateArray().Select(v=>v.GetInt32()).ToHashSet();
                for(int i=0;i<world.Length;i++)
                {
                    if(!visible.Contains(i))continue;
                    var a=world[i].Translation;
                    var b=world[parents[i]].Translation;
                    if(i!=0 && visible.Contains(parents[i]))g.DrawLine(link,a.X,a.Y,b.X,b.Y);
                    g.FillEllipse(dot,a.X-9,a.Y-9,18,18);
                }
            }
        }
        return pixels;
    }
}
