using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using CakePet.Windows.CursorRig;

namespace CakePet.Core;

// JNI direct buffers are borrowed only during the call. Session keys are numeric
// IDs, never managed object addresses. Eviction triggers transparent reloading.
public static unsafe class Bridge
{
    static readonly Dictionary<long,RolePackage> Packs=new();
    static readonly Dictionary<long,RolePackage> Previews=new();
    static void* Address(nint env,nint buf)=>((delegate* unmanaged<nint,nint,void*>)(*(nint**)env)[230])(env,buf);
    static long Size(nint env,nint buf)=>((delegate* unmanaged<nint,nint,long>)(*(nint**)env)[231])(env,buf);

    [UnmanagedCallersOnly(EntryPoint="Java_com_cx_cakepet_RigNative_execute")]
    public static int Execute(nint env,nint self,nint request,nint result)
    {
        try{
            long size=Size(env,request),limit=Size(env,result);
            if(size<12||size>32*1024*1024||limit<16||limit>8*1024*1024)return -3;
            using var input=new UnmanagedMemoryStream((byte*)Address(env,request),size);
            using var output=new UnmanagedMemoryStream((byte*)Address(env,result),0,limit,FileAccess.Write);
            return Process(input,output);
        }catch(Exception){return -3;}
    }
    public static int Process(Stream input,Stream output)
    {
        lock(Packs){
            using var r=new BinaryReader(input,Encoding.UTF8,true);
            var id=r.ReadInt64();var op=r.ReadInt32();
            var sessions=id<0?Previews:Packs;
            if(op==0){
                using var doc=JsonDocument.Parse(input);
                var pack=new RolePackage(doc.RootElement);
                if(sessions.Count>=(id<0?4:12))sessions.Remove(sessions.Keys.First());
                sessions[id]=pack;return pack.Modes.Count;
            }
            if(!sessions.TryGetValue(id,out var p))return -1;
            string name=Encoding.UTF8.GetString(r.ReadBytes(r.ReadInt32()));
            if(op==7)return p.Playback(name);
            if(op==1)return p.Modes.ContainsKey(name)?1:0;
            var player=r.ReadInt64();var frame=r.ReadInt32();var age=r.ReadInt32();var duration=r.ReadInt32();
            var now=r.ReadInt64();var x=r.ReadDouble();int facing=r.ReadInt32();float flight=r.ReadSingle();
            int side=r.ReadInt32();if(side<8||side>1024)return -2;
            float gazeX=0,gazeY=0;
            if(input.Length-input.Position>=8 && op==2){gazeX=r.ReadSingle();gazeY=r.ReadSingle();}
            using var w=new BinaryWriter(output,Encoding.UTF8,true);
            Graphics.Output=w;
            try{
                void Point(int index,float[] matrix,float width,float height){
                    w.Write(10);w.Write(index);
                    foreach(float value in matrix)w.Write(value);
                }
                if(!p.Render(player,name,frame,age,duration,now,x,facing,flight,side,op is 3 or 6 or 9 or 11,op==4,op is 5 or 6,op is 8 or 9 or 10 or 11 ? Point : null,op is 10 or 11,gazeX,gazeY))return -2;
                w.Write(0);return (int)output.Position;
            }finally{Graphics.Output=null!;SkeletalRigAsset.Models=null;}
        }
    }
}
