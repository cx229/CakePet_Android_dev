using System.Runtime.InteropServices;
namespace CakePet.Windows.CursorRig;

// Send the projected capsules and camera to the Android GLES 3 fragment shader.
internal sealed class Renderer
{
    public static readonly Renderer Shared=new();
    public unsafe byte[] Draw(RigFrame f,int side,float scale,float ox,float oy)
    {
        var u=f.u;int n=Math.Min(f.prims.Count,100);
        u.view.x=scale;u.view.y=side;u.view.z=n;u.headC.x-=ox;u.headC.y-=oy;
        var w=Graphics.Output;w.Write(9);w.Write(n);
        w.Write(new ReadOnlySpan<byte>(&u,sizeof(Uniforms)));
        for(int i=0;i<n;i++){
            var q=f.prims[i];
            q.a.x-=ox;q.a.y-=oy;q.b.x-=ox;q.b.y-=oy;
            q.sh.x-=ox;q.sh.y-=oy;q.sh.z-=ox;q.sh.w-=oy;
            w.Write(new ReadOnlySpan<byte>(&q,sizeof(Prim)));
        }
        return [];
    }
}
