namespace CakePet.Core;

// A gesture is evaluated on the mode clock. The six short "wait" keys
// animate the reaction mark and repeat several times during a single nod.
internal readonly record struct HeadGesture(float Yaw,float Pitch,float Roll,float Droop)
{
    private static float Ease(float t)
    {
        t=Math.Clamp(t,0,1);
        return t*t*(3-2*t);
    }

    public HeadGesture Scale(float weight)=>new(Yaw*weight,Pitch*weight,Roll*weight,Droop*weight);

    public static HeadGesture Sample(string id,CatPose key,CatPose body,long ms,HeadGesture previous)
    {
        if(!key.HasBody)return default;
        if(id is "静坐" or "探头")return previous.Scale(1-Ease(ms/180f));
        if(id=="高兴-探头"&&key.Peek>.99f&&key.Has("joy"))
        {
            // Follow the interpolated key, including the return across the seam.
            float phase=Array.Find(body.Layers,l=>l.Kind=="joy").Phase;
            float turn=1-2*phase;
            return new HeadGesture(.84f*turn,.42f-.27f*turn*turn,0,0).Scale(Ease(ms/80f));
        }
        if(!key.Has("wait"))return default;
        if(id is "摸头低落" or "摸头低落-探头")
        {
            // Sink into the first nod, then only partly lift the chin on each breath.
            float t=(Math.Max(0,ms-380)%1720)*(MathF.Tau/1720);
            float depth=.72f+.23f*MathF.Cos(t);
            return new HeadGesture(-.27f-.13f*MathF.Sin(t),-depth,-6*depth,depth)
                .Scale(Ease(ms/380f));
        }
        if(id is "吸引落空" or "吸引落空-探头")
        {
            // Look up first, check both sides with a pause, then look up again.
            float t=ms%1320;
            float right=Ease((t-140)/210)-Ease((t-490)/240);
            float left=Ease((t-490)/240)-Ease((t-950)/280);
            return new HeadGesture(.71f*right-.63f*left,.93f-.50f*right-.79f*left,
                -9*right+7*left,0).Scale(Ease(ms/150f));
        }
        return default;
    }
}

public sealed partial class CatPose
{
    public float HeadPitch {get;private set;}
    public bool TurningFace=>TurningJoy||HeadPitch!=0;

    // Modify a display copy only. The spring state and the shared wait keys
    // also serve other clips (including 宕机) and must stay in bind space.
    internal CatPose TurnHead(HeadGesture motion)
    {
        if(motion==default)return this;
        var p=TargetCopy();
        float yaw=motion.Yaw,pitch=motion.Pitch;
        p.HeadPitch=pitch;
        p.shape[13]=yaw;
        ref var skull=ref p.local[5];
        skull.Y-=(22-16*Peek)*pitch;
        // Ease out the quick wait-loop wobble as the longer gesture takes over.
        if(Has("wait"))skull.Z*=1-Math.Min(1,2*Math.Abs(pitch)+Math.Abs(yaw));
        skull.Z+=motion.Roll*(1-.24f*Peek);
        // Project the face around the skull. The nearer eye advances while
        // the far eye recedes. Pitch shortens the eye-to-chin distance on a bow.
        for(int side=-1;side<=1;side+=2)
        {
            ref var eye=ref p.local[side<0?8:9];
            eye.X+=50*yaw-7*side*yaw*yaw;
            eye.Y-=48*pitch-1.5f*side*yaw*pitch;
            ref var ear=ref p.local[side<0?6:7];
            ear.X+=13*yaw;
            ear.Y+=13*pitch+24*motion.Droop;
            ear.Z+=side*(18*motion.Droop-5*pitch);
        }
        p.local[10].X+=57*yaw;
        p.local[10].Y-=42*pitch+18*pitch*pitch;
        return p;
    }
}
