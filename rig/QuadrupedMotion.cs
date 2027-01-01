using System.Numerics;

namespace CakePet.Core;

// Adapted from brocketdesign/cat-cursor windows/Pose.cs @ 3204369.
// X forward, Y lateral, Z up. No image coordinates, colours or joint ids.
internal static class QuadrupedMotion
{
    internal static Vector3 Foot(float cycle,bool fore,bool near)
    {
        float phase=cycle+(fore?0:.08f)+(near==fore?0:.5f);
        phase-=MathF.Floor(phase);
        float q=Math.Max(0,(phase-.55f)/.45f);
        return new(phase<.55f?1-2*phase/.55f:2*q*q*(3-2*q)-1,
            near?-1:1,MathF.Sin(MathF.PI*q));
    }

    internal static void Spring(ref float x,ref float v,float target,float frequency,float damping,float h)
    {
        v=(v+h*frequency*frequency*(target-x))/(1+2*damping*frequency*h);
        x+=v*h;
    }
}

// Adapter for opt-in cat/1 clips. Authored local coordinates remain the
// rest pose of each character. Never integrate into the shared asset.
public sealed partial class CatPose
{
    internal string Drive { get; private set; }="";
    internal float Phase { get; private set; }
    public bool TurningJoy {get;private set;}
    internal bool Driven=>Drive is "stride" or "rest" or "carry";

    // Optional contact offsets in leg lengths. Three beats, four feet per beat.
    internal Vector2[]? Contacts {get; private set;}
    private Vector2 Contact(float cycle,int foot)
    {
        float u=3*(cycle-MathF.Floor(cycle));
        int k=(int)u;
        float t=u-k;
        Vector2 At(int n)=>Contacts![((k+n+3)%3)*4+foot];
        // Cyclic Hermite path, continuous velocity even across the loop seam.
        return Vector2.Lerp(At(0),At(1),t*t*(3-2*t))+
            .5f*t*(1-t)*((1-t)*(At(1)-At(-1))-t*(At(2)-At(0)));
    }
    internal CatPose Target(float age)
    {
        var p=TargetCopy();
        if(Drive!="stride")return p;
        float cycle=Phase+age/3, w=cycle*2*MathF.PI;
        float bob=MathF.Sin(2*w)*(Contacts==null?1:.33f);
        p.local[1].Y+=5*bob;
        p.local[3].Y-=8*bob;
        p.local[5].X+=3*MathF.Sin(2*w+.6f);
        p.local[5].Y+=4.5f*MathF.Sin(2*w-.8f);
        p.local[5].Z+=1.25f*MathF.Sin(w-.38f);
        p.local[6].Z+=1.6f*MathF.Sin(2*w-1.3f);
        p.local[7].Z-=1.3f*MathF.Sin(2*w-1.5f);
        p.shape[6]+=.009f*MathF.Sin(2*w+.5f);
        for(int j=13;j<=22;j+=3)
        {
            bool fore=j<19,near=j is 13 or 19;
            var foot=QuadrupedMotion.Foot(cycle,fore,near);
            var leg=local[j-1]+local[j];
            float length=Math.Clamp(MathF.Abs(leg.Y),60,250);
            // Project depth into the near/far contact lines. Cancel torso bob.
            var delta=new Vector3(length*.21f*foot.X,
                -length*.16f*foot.Z+(fore?3:-5)*bob-3*foot.Y,0);
            if(Contacts!=null)
            {
                Vector2 offset=length*Contact(cycle,(j-13)/3);
                delta=new Vector3(offset.X,offset.Y+(fore?3:-5)*bob,0);
            }
            p.local[j-1]+=delta*.43f;
            p.local[j]+=delta*.57f;
        }
        float wave=Contacts==null?1:.38f;
        p.local[23].Z+=3*wave*MathF.Sin(w);
        for(int j=24;j<29;j++)
        {
            float u=(j-23)/5f;
            p.local[j].Z+=wave*(1+6*u*u)*MathF.Sin(w-3.7f*u);
        }
        return p;
    }

    // Four simulation intervals per authored link. A pose snapshot owns its
    // offsets; only a live pet owns the spring velocities.
    public const int TailSteps=24;
    private float[]? tailBend;
    public float TailOffset(int index)=>tailBend?[index]??0;

    internal sealed class Dynamics
    {
        private readonly Vector3[] velocity=new Vector3[Count];
        private readonly float[] tailSpeed=new float[TailSteps+1];
        private readonly float[] rates=new float[14];
        private CatPose? state;
        private long stamp;
        internal bool Active {get;private set;}
        internal void Reset()
        {
            state=null;Active=false;
            Array.Clear(velocity);Array.Clear(rates);Array.Clear(tailSpeed);
        }
        internal CatPose Advance(CatPose key,float age,long now)
        {
            var target=key.Target(age);
            if(state==null||now<stamp||now-stamp>500)
            {
                Reset();stamp=now;Active=key.Drive=="stride";
                return state=target;
            }
            if(now==stamp||(!Active&&state==key)){stamp=now;return Display(state);}
            int steps=(int)Math.Ceiling((now-stamp)*.24);
            float dt=(now-stamp)*.001f/steps;
            stamp=now;
            var prev=state;
            var result=key.TargetCopy();
            bool moving=key.Drive=="stride";
            bool carry=key.Drive=="carry";
            // The default rest spring averages out opposing 100 ms keys.
            // Drive just the head chain faster. Ear tips trail the skull.
            bool turningJoy=key.TurningJoy;
            for(int i=0;i<Count;i++)
            {
                var a=prev.local[i];
                var b=target.local[i];
                b.Z=a.Z+MathF.IEEERemainder(b.Z-a.Z,360);
                float stride=prev.Side*target.Side;
                float rate=i switch
                {
                    6 or 7=>23, 5=>22, >=23=>23-(i-23)*1.2f,
                    >=11=>19+79*stride*stride*stride*stride, _=>21
                };
                float damping=i is 6 or 7 ? .62f : i>=23 ? .84f : .96f;
                if(turningJoy&&i is >=4 and <=10)
                {
                    rate=i switch{6 or 7=>30,4=>37,_=>42};
                    damping=i is 6 or 7 ? .72f : .88f;
                }
                if(carry)
                {
                    // Respond first at the grab point. Keep the independently
                    // filtered pelvis, feet and tail progressively softer.
                    rate=i switch { 0=>52, 1=>36, <=5=>43, 6 or 7=>30,
                        <=16=>39, <=22=>34, _=>29-(i-23)*1.45f };
                    damping=i==0?.99f:i>=17?.81f:.9f;
                }
                ref var v=ref velocity[i];
                for(int n=0;n<steps;n++)
                {
                    v=(v+dt*rate*rate*(b-a))/(1+2*damping*rate*dt);
                    a+=v*dt;
                }
                result.local[i]=a;
                moving|=Vector3.DistanceSquared(b,a)>.0025f||v.LengthSquared()>.25f;
            }
            for(int i=0;i<rates.Length;i++)
            {
                float a=prev.shape[i],b=target.shape[i];
                float rate=i switch {0=>68,5=>20,8=>key.Drive=="rest"?15:17,10=>22,_=>22};
                if(turningJoy&&i==13)rate=42;
                if(carry&&i is 5 or 8 or 10)rate=40;
                for(int n=0;n<steps;n++)
                    QuadrupedMotion.Spring(ref a,ref rates[i],b,rate,1,dt);
                result.shape[i]=a;
                moving|=MathF.Abs(a-b)>.0005f||MathF.Abs(rates[i])>.01f;
            }
            result.tailBend=new float[TailSteps+1];
            float turn=0;
            for(int j=1;j<TailSteps;j++)
            {
                if((j-1)%4==0)turn+=velocity[23+(j-1)/4].Z;
                float u=j/(float)TailSteps;
                float goal=-Math.Clamp(turn*.029f,-12,12)*u*u;
                float x=prev.TailOffset(j);
                for(int n=0;n<steps;n++)
                    QuadrupedMotion.Spring(ref x,ref tailSpeed[j],goal,35-16*u,.83f,dt);
                result.tailBend[j]=x;
                moving|=MathF.Abs(x)>.05f||MathF.Abs(tailSpeed[j])>.4f;
            }
            // Keep the shoulder over the supporting forefeet while the
            // pelvis settles. Apply the correction only to the display copy.
            Active=moving;
            state=moving?result:key;
            return Display(state);
        }
        private static CatPose Display(CatPose state)
        {
            float crouch=4*state.Side*Math.Max(0,1-state.Side-state.Hang);
            if(crouch<.01f)return state;
            var display=state.TargetCopy();
            display.local[1].Y+=23*crouch;
            display.local[3].Y-=16*crouch;
            display.local[5].Y+=11*crouch;
            for(int j=13;j<=22;j+=3)
                display.local[j].Y-=(j<19?7:23)*crouch;
            return display;
        }
    }
    private CatPose TargetCopy()
    {
        var p=(CatPose)MemberwiseClone();
        p.local=(Vector3[])local.Clone();p.shape=(float[])shape.Clone();
        return p;
    }
}
