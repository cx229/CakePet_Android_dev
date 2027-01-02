using System.Numerics;

namespace CakePet.Core;

// Use the ordinary sitting key as the entry and exit contact. Shapes and
// clocks belong to the sampled pet, never to the shared idle key.
public sealed partial class CatPose
{
    public string RestStyle {get;private set;}="";
    public float RestAmount {get;private set;}
    public float Breath {get;private set;}
    public float Yawn {get;private set;}
    public float Stomp {get;private set;}
    public bool Asleep=>RestAmount>.78f&&RestStyle is not ("stretch" or "flop");
    public static int RestPreview(string? gesture)=>gesture switch
    {
        "doze"=>1390,"startle"=>1470,"yawn"=>1370,"wake"=>740,"stretch"=>1590,
        "loaf" or "prone" or "coil" or "deepCoil" or "sideNap" or "cover" or "sprawl" or "flop"=>3180,
        "boxNap"=>3600,"sleepCycle"=>8370,_=>0
    };

    private CatPose RestSample(string gesture,long ms)
    {
        static float S(float x)
        {
            x=Math.Clamp(x,0,1);return x*x*(3-2*x);
        }
        // Infinite/timed editor loops reuse the gesture clock, but never
        // re-enter a sleeping pose on each repeat of the underlying idle key.
        int period=gesture switch
        {
            "doze" or "stretch"=>3200,"startle"=>2800,"yawn"=>2900,"wake"=>2450,
            "sleepCycle"=>26000,"flop"=>5000,_=>12000
        };
        bool sustain=Comic?.SustainSleep==true&&gesture is "loaf" or "prone" or "coil" or "deepCoil" or "sideNap" or "cover" or "sprawl";
        float t=sustain?ms:ms>0&&ms%period==0?period:ms%period;
        bool cycle=gesture=="sleepCycle";
        if(cycle)
        {
            if(t<3200)gesture="doze";
            else if(t<6100){gesture="yawn";t-=3200;}
            else if(t<22800){gesture="coil";t-=6100;}
            else {gesture="stretch";t-=22800;}
        }
        if(gesture is "doze" or "startle")
        {
            bool jump=gesture=="startle";
            float nod=S(t/1390)*(1-S((t-1510)/(jump?125:640)));
            if(!jump)nod+=.52f*S((t-2180)/490)*(1-S((t-2670)/500));
            float surprise=jump?S((t-1480)/155)*(1-S((t-1670)/480)):0;
            var p=TurnHead(new(-nod*.22f+surprise*.24f,-nod*.61f+surprise*.54f,8*nod-5*surprise,.6f*nod));
            p.local[5].Y+=50*nod-25*surprise;
            p.shape[0]=Math.Max(Blink,S(nod*1.35f));
            p.local[6].Z-=12*surprise;p.local[7].Z+=12*surprise;
            return p;
        }
        if(gesture=="yawn")
        {
            float y=S((t-320)/900)*(1-S((t-1670)/750));
            float dip=S(t/330)*(1-S((t-330)/310));
            var p=TurnHead(new(.09f*y,.83f*y-.32f*dip,-5*y,.47f*y));
            p.shape[0]=Math.Max(Blink,S((t-90)/510)*(1-S((t-2210)/510)));
            p.local[5].Y-=y*9;
            p.Yawn=y*(.97f+.03f*MathF.Sin(t*.016f));
            p.shape[3]=p.Yawn;
            return p;
        }
        if(gesture=="boxNap")
        {
            // Use the ordinary jump key for flight, then settle behind the front flap.
            if(ms>=1650&&Drive=="rest")return FoldOnFloor("coil",ms-1650);
            if(Reach>.3f)
            {
                // Lift the tail in a curve at takeoff, then unfurl it over the rim.
                float tuck=1-S((ms-700)/225f);
                var flight=Flight(1-S((ms-700)/190f),S((ms-1090)/210f));
                if(tuck>0)
                {
                    flight.local[23].Z+=25*tuck;
                    flight.local[24].Z+=16*tuck;
                    for(int j=25;j<=28;j++)flight.local[j].Z+=11*tuck;
                }
                return flight;
            }
            float load=Pulse(ms,320,615,700);
            float land=Pulse(ms,1300,1380,1530);
            var p=TurnHead(new HeadGesture(.85f,-.32f+.5f*load,0,.2f*load));
            p.local[5].Y+=42*load+38*land;
            p.shape[0]=Math.Max(Blink,Math.Max(land,S((ms-1400)/220f)));
            return p;
        }
        if(gesture=="prone"&&Flat>.99f)return ProneNap(ms);
        if(Drive!="rest"||Peek>.01f||Side>.12f||Hang>.12f||Dizzy>.1f)return this;
        if(gesture is "sideNap" or "cover")return SideSleep(gesture,ms);
        if(gesture=="stretch")return cycle&&t>=3100?this:PlayStretch(t);
        if(gesture is "loaf" or "coil" or "deepCoil" or "flop")return FoldOnFloor(gesture,t);
        bool wake=gesture=="wake";
        float w=wake?1-S((t-810)/1320):sustain?S(t/1140):S(t/1140)*(1-S((t-10300)/1420));
        if(w<=0)return this;
        string style=gesture;
        float breath=MathF.Sin(MathF.Tau*(t%3540)/3540);
        float twitch=S((t%6700-2520)/110)*(1-S((t%6700-2630)/240));
        var q=TurnHead(new HeadGesture(style=="prone"?.22f:0,-.1f,0,.37f).Scale(w));
        q.RestAmount=w;q.RestStyle=style;q.Breath=breath;
        q.shape[0]=Math.Max(Blink,wake?1-S((t-460)/710):S(w*1.32f));
        q.shape[6]=1-w*.04f;
        q.local[6].Z-=w*(twitch*14+3*breath);
        q.local[7].Z+=w*twitch*5;
        // Coordinates in the unscaled canvas. Rebuild local chains so artwork,
        // mount points, outlines and the skeleton overlay all use the same joints.
        Vector2 hip,head,fore,far;
        switch(style)
        {
            case "prone": hip=new(407,855);head=new(634,793);fore=new(546,953);far=new(687,953);break;
            case "sprawl": hip=new(396,880);head=new(625,819);fore=new(884,949);far=new(807,921);break;
            default: hip=new(462,849);head=new(509,736);fore=new(474,913);far=new(564,913);break;
        }
        hip.Y-=breath*7;
        head.Y-=breath*3;
        var chest=Vector2.Lerp(hip,head,.69f)+new Vector2(0,38);
        var spine=Vector2.Lerp(hip,chest,.5f)-new Vector2(0,18+breath*5);
        void Set(int j,Vector2 v,float angle=0)=>q.local[j]=Vector3.Lerp(q.local[j],new Vector3(v,angle),w);
        Set(1,hip-new Vector2(500,802));Set(2,spine-hip);Set(3,chest-spine);
        Set(4,(head-chest)*.47f);Set(5,(head-chest)*.53f);
        void Leg(int j,Vector2 basePoint,Vector2 toe,float sign)
        {
            var start=new Vector2(sign*46,16);
            var delta=toe-basePoint-start;
            var elbow=delta*.52f+new Vector2(-17,7);
            Set(j,start);Set(j+1,elbow);Set(j+2,delta-elbow);
        }
        Leg(11,chest,fore,-1);Leg(14,chest,far,1);
        Leg(17,hip,new(hip.X-80,952),-1);
        Leg(20,hip,new(hip.X+40,947),1);
        if(!wake)q.shape[5]*=1-S(w*2.45f);
        return q;
    }
}
