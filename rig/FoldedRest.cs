using System.Numerics;

namespace CakePet.Core;

public sealed partial class CatPose
{
    public bool CurledUp=>RestStyle is "coil" or "deepCoil";
    public bool FoldedRest=>CurledUp||RestStyle is "loaf" or "flop";

    // The wrists and ankles belong to the support plane, even when tucked
    // out of sight. Let the ribcage move between them and the head.
    private CatPose FoldOnFloor(string style,float t)
    {
        bool deep=style=="deepCoil",coil=deep||style=="coil",flop=style=="flop";
        float phase=(t+(deep?3270:coil?1450:0))%(flop?5000:6000);
        float breath=MathF.Sin(MathF.Tau*phase/(flop?5000:3000));
        float nod=Pulse(phase,760,1880,3260);
        float ear=flop?Pulse(phase,1250,1460,2120):Pulse(phase,3280,3410,3720);
        float tip=flop?Pulse(phase,3130,3480,4270):Pulse(phase,3690,4110,4780);
        var face=style switch
        {
            "loaf"=>new HeadGesture(.82f,-.47f-.12f*nod,0,.41f),
            "coil" or "deepCoil"=>new HeadGesture(-1,-.6f,0,.5f),
            _=>new HeadGesture(0,-.16f,0,.9f+.1f*nod)
        };
        var q=TurnHead(face);
        q.RestAmount=1;q.RestStyle=style;q.Breath=breath;
        q.shape[0]=flop?.58f+.1f*nod+.42f*Pulse(phase,2520,2810,3230):1;
        q.shape[5]=flop?0:1;
        q.shape[6]=flop?.9f-.035f*nod:.97f;
        q.local[6].Z-=ear*11+2*breath;
        q.local[7].Z+=3*breath+5*nod;
        switch(style)
        {
            case "loaf":
            {
                var hip=new Vector2(386,826);
                var chest=new Vector2(565,830-6*breath);
                var head=new Vector2(604,747-4*breath+12*nod);
                q.RestChain(hip,new(464,792-9*breath),chest,head,6+2*nod);
                // In three-quarter view the far lid and ear recede behind the cheek.
                q.local[6].X=-104;q.local[7].X=132;
                q.local[7].Y+=9;
                q.local[8].X=1;q.local[9].X=124;
                q.local[10].X=77;
                q.RestLimb(11,chest,new(490,821),new(451,922),new(525,943));
                q.RestLimb(14,chest,new(627,822),new(678,918),new(608,943));
                q.RestLimb(17,hip,new(330,842),new(300,911),new(386,942));
                q.RestLimb(20,hip,new(420,849),new(443,909),new(474,930));
                // Full-length lap curl. Plant the lower arc and flick only the tuft.
                q.RestPlume(new(-104,-16),[115,39,8,0,-2,-2],74,0);
                q.local[27].Z-=2*tip;
                q.local[28].Z-=4*tip;
                break;
            }
            case "coil":
            case "deepCoil":
            {
                // The spine arcs up the back, across the shoulders, then
                // in toward the tucked hind feet. The tail cradles the jaw.
                var hip=new Vector2(360,755);
                var chest=new Vector2(627,684-5*breath);
                var head=deep?new Vector2(583-5*nod,770+6*nod):new Vector2(612-5*nod,789+3*nod);
                q.RestChain(hip,new(455,664-10*breath),chest,head,1.4f*nod);
                // Side profile and the back of the skull have different visible
                // surfaces. Keep the ear clip, muzzle and lids on those surfaces.
                q.local[6]=deep?new(-76,-101,-22-8*ear):new(-105,-103,-22-8*ear);
                q.local[7]=deep?new(102,9,62+5*ear):new(31,-89,12+6*ear);
                q.local[8]=new(-153,12,0);
                q.local[9]=new(-84,7,0);
                q.local[10]=deep?new(-114,75,0):new(-141,74,-19);
                q.RestLimb(11,chest,new(521,763),new(504,864),new(434,894));
                q.RestLimb(14,chest,new(631,769),new(675,873),new(595,914));
                q.RestLimb(17,hip,new(303,764),new(deep?424:386,749),new(deep?455:416,885));
                q.RestLimb(20,hip,new(411,787),new(421,868),new(502,909));
                q.RestPlume(new(-103,-12),[94,58,28,5,deep?-16:-5,deep?-33:-8],79,0);
                // The lower arc stays planted while the tuft nuzzles the cheek.
                q.local[27].Z-=2*tip;
                q.local[28].Z-=4*tip-2*nod;
                break;
            }
            default:
            {
                var hip=new Vector2(517,813);
                var chest=new Vector2(546,879+5*nod);
                var head=new Vector2(547,850+6*nod);
                q.RestChain(hip,new(509,877-7*breath+12*nod),chest,head,0);
                q.RestLimb(11,chest,new(435,855),new(362,916),new(269,949));
                q.RestLimb(14,chest,new(655,855),new(730,916),new(825,949));
                q.RestLimb(17,hip,new(408,825),new(307,863),new(370,921));
                q.RestLimb(20,hip,new(623,826),new(733,863),new(685,921));
                q.RestPlume(new(-98,25),[168,155,150,162,179,183],55,8*tip-1.5f*nod);
                break;
            }
        }
        return q;
    }
}
