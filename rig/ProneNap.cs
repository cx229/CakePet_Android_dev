using System.Numerics;

namespace CakePet.Core;

public sealed partial class CatPose
{
    public bool IsProneNap=>RestStyle=="proneNap";
    public bool Reclining=>RestStyle is "sideNap" or "cover";
    public bool LongStretch=>RestStyle=="stretch";

    // The loaded crawl key owns all contacts. Let CatTransition handle a mode
    // change, just as for 趴着. Sleep only modifies the displayed sample.
    private CatPose ProneNap(long t)
    {
        var p=TargetCopy();
        p.RestStyle="proneNap";
        p.RestAmount=1;
        p.Breath=MathF.Sin(MathF.Tau*((t-1870)%3540)/3540);
        float flick=Pulse(t%6700,4930,5050,5310);
        p.shape[0]=1;
        p.shape[6]-=.014f;
        p.local[2].Y-=10*p.Breath;
        p.local[3].Y+=10*p.Breath;
        p.local[5].Y-=4;
        p.local[6].Z-=7+12*flick;
        p.local[7].Z+=6+2*p.Breath;
        p.local[8].Y+=10;
        p.local[9].Y+=10;
        p.local[10].Y+=6;
        p.local[23].Y+=14;
        p.local[23].Z+=1.8f;
        float twitch=11*Pulse(t%6800,3500,3920,4480)+1.5f*p.Breath;
        for(int j=24;j<=28;j++)p.local[j].Z+=twitch*(2*(j-23)-1)/25f;
        return p;
    }

    private static float Pulse(float t,float from,float peak,float until)
    {
        float u=Math.Clamp(t<peak?(t-from)/(peak-from):(until-t)/(until-peak),0,1);
        return u*u*(3-2*u);
    }

    // Pose contacts are specified in the same coordinates as the rig editor,
    // then turned back into local bones for the skin, accessories and overlay.
    private void RestChain(Vector2 hip,Vector2 spine,Vector2 chest,Vector2 head,float angle)
    {
        local[1]=new(hip-new Vector2(local[0].X,local[0].Y),0);
        local[2]=new(spine-hip,0);
        local[3]=new(chest-spine,0);
        local[4]=new((head-chest)*.45f,0);
        local[5]=new((head-chest)*.55f,angle);
    }

    private void RestLimb(int j,Vector2 anchor,Vector2 root,Vector2 bend,Vector2 toe)
    {
        local[j]=new(root-anchor,0);
        local[j+1]=new(bend-root,0);
        local[j+2]=new(toe-bend,0);
    }

    private void RestPlume(Vector2 root,ReadOnlySpan<float> angles,float length,float tilt)
    {
        float last=0;
        for(int i=0;i<6;i++)
        {
            float direction=angles[i]+tilt*i*i/25;
            local[23+i]=new(i==0?root:new Vector2(length,0),direction-last);
            last=direction;
        }
        local[29]=new(length,0,0);
    }

    private CatPose SideSleep(string style,long t)
    {
        bool cover=style=="cover";
        float b=MathF.Sin(MathF.Tau*(t%3540)/3540);
        float nuzzle=Pulse(t%6000,1250,2050,3550);
        float ear=Pulse(t%6000,4100,4200,4520);
        float tail=Pulse(t%6000,3400,3750,4370);
        var q=TurnHead(new HeadGesture(-.14f,-.12f,0,.47f));
        q.RestAmount=1;q.RestStyle=style;q.Breath=b;
        q.shape[0]=1;q.shape[5]=0;q.shape[6]=.93f;
        var hip=new Vector2(390,843);
        var chest=new Vector2(539,808-3*b);
        var head=cover?new Vector2(711-7*nuzzle,782):new Vector2(727-5*nuzzle,781);
        q.RestChain(hip,new(451,779-9*b),chest,head,cover?32+4*nuzzle:65+2.5f*nuzzle);
        q.local[6].Z-=10*ear;
        q.local[7].Z+=2*b;
        // One foreleg supports the cheek. The other lies on top of it or
        // folds back across the brow while its upper arm stays on the ribs.
        q.RestLimb(14,chest,new(570,843),new(613,924),new(710,949));
        if(cover)q.RestLimb(11,chest,new(510,820),new(562,806-6*nuzzle),new(649+16*nuzzle,765-24*nuzzle));
        else q.RestLimb(11,chest,new(509,827),new(548,894+3*b),new(633+11*nuzzle,925-5*nuzzle));
        q.RestLimb(17,hip,new(367,825),new(433,861-3*b),new(478,948));
        q.RestLimb(20,hip,new(365,883),new(412,943),new(509,952));
        if(cover)q.RestPlume(new(-65,13),[143,150,168,173,182,192],43,23*tail+2*b);
        else q.RestPlume(new(-65,7),[139,142,155,174,195,211],43,16*tail+2*b);
        return q;
    }

    // Play the stretch itself: load the hocks, lift the hips and push the
    // shoulders down between the planted forefeet, then release the back.
    private CatPose PlayStretch(float t)
    {
        float load=Pulse(t,0,1100,3200);
        float reach=Pulse(t,230,1590,3200);
        float deep=Pulse(t,1070,2000,2830);
        float lift=43*load+32*reach;
        float dip=48*reach+11*deep;
        var q=TurnHead(new HeadGesture(.89f,-.18f-.24f*reach,0,.24f));
        q.RestAmount=1;q.RestStyle="stretch";
        q.shape[5]=0;q.shape[6]=.98f-.065f*reach;
        q.shape[0]=Math.Max(Blink,Math.Clamp(1.75f*reach,0,1));
        // Keep the walking proportions (185 between pelvis and chest).
        // The forelegs reach ahead of the ribcage while the pelvis lifts.
        var hip=new Vector2(405-14*load,789-lift);
        var chest=new Vector2(598+28*reach,785+dip);
        var head=new Vector2(716+7*reach,708+dip);
        var spine=Vector2.Lerp(hip,chest,.50f)-new Vector2(0,14+8*reach);
        q.RestChain(hip,spine,chest,head,2+5*reach);
        q.RestLimb(11,chest,chest+new Vector2(6,10),new(671,900+14*reach),new(787,951));
        q.RestLimb(14,chest,chest+new Vector2(64,-14),new(744,873+17*reach),new(863,921));
        q.RestLimb(17,hip,hip+new Vector2(-44,12),new(325+13*load,869-.60f*lift),new(345,948));
        q.RestLimb(20,hip,hip+new Vector2(40,10),new(436+9*load,865-.56f*lift),new(444,938));
        q.RestPlume(new(-63,-47),[214,237,257,279,310,348],56,-30*load+18*deep);
        return q;
    }
}
