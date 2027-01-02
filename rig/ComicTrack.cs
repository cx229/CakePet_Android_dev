using System.Globalization;
using System.Text.Json;

namespace CakePet.Core;

// Per-animation cues, never part of the palette or the shared skeleton.
public sealed record ComicTrack(string Gesture,string Tail,int Side,string Bubble,string Frame,
    string Text,int Dots,int Position,bool Waves,bool Anger,bool Sweat,bool Smoke,int Delay,bool Zzz,bool Puff,bool Sigh)
{
    public bool SustainSleep {get;init;}
    public static ComicTrack? Read(JsonElement mode)
    {
        if(!mode.TryGetProperty("comic",out var data)||data.ValueKind!=JsonValueKind.Object)return null;
        string Str(string key)=>data.TryGetProperty(key,out var x)&&x.ValueKind==JsonValueKind.String?x.GetString()??"":"";
        int Num(string key,int fallback=0)=>data.TryGetProperty(key,out var x)&&x.ValueKind==JsonValueKind.Number&&x.TryGetInt32(out int n)?n:fallback;
        bool On(string key)=>data.TryGetProperty(key,out var x)&&x.ValueKind==JsonValueKind.True;
        string Pick(string key,params string[] options)=>options.Contains(Str(key))?Str(key):"";
        string text=Str("text").Replace('\r',' ').Replace('\n',' ').Trim();
        if(text.Length>12)
        {
            var breaks=StringInfo.ParseCombiningCharacters(text);
            if(breaks.Length>12)text=text[..breaks[12]];
        }
        var cue=new ComicTrack(Pick("gesture","sulk","angry","tremble","scream","blank","rage","stomp","cool",
            "doze","startle","yawn","loaf","prone","coil","boxNap","deepCoil","sideNap","cover","sprawl","flop","stretch","wake","sleepCycle"),
            Pick("tail","curl","tap","lash","shake"),Num("side")==1?1:-1,
            Pick("bubble","dots","scribble","text","question","alert","heart","empty"),
            Pick("frame","cloud","burst","none"),text,Math.Clamp(Num("dots",3),1,6),Math.Sign(Num("position")),
            On("waves"),On("anger"),On("sweat"),On("smoke"),Math.Clamp(Num("delay"),0,5000),On("zzz"),On("puff"),On("sigh"));
        return cue.Gesture==""&&cue.Tail==""&&cue.Bubble==""&&!cue.Waves&&!cue.Anger&&!cue.Sweat&&!cue.Smoke&&!cue.Zzz&&!cue.Puff&&!cue.Sigh?null:cue;
    }
}

public sealed partial class CatPose
{
    public ComicTrack? Comic {get;private set;}
    public long ComicTime {get;private set;}
    public float SideCurl {get;private set;}
    public float Cry {get;private set;}
    public CatPose WithComic(ComicTrack? cue)
    {
        if(Comic==cue)return this;
        var copy=(CatPose)MemberwiseClone();
        copy.Comic=cue;
        return copy;
    }

    internal CatPose Perform(ComicTrack? cue,long ms)
    {
        if(cue==null)return WithComic(null);
        static float Ease(float x){x=Math.Clamp(x,0,1);return x*x*(3-2*x);}
        bool move=HasBody&&(cue.Gesture!=""||cue.Tail!="");
        var pose=move?TargetCopy():(CatPose)MemberwiseClone();
        pose.Comic=cue;pose.ComicTime=Math.Max(0,ms);
        if(!move)return pose;
        if(RestPreview(cue.Gesture)>0)return pose.RestSample(cue.Gesture,ms);
        float t=ms%3200;
        float enter=Ease(t/310),hold=enter*(1-Ease((t-2750)/450));
        float beat=MathF.Sin(t*.044f);
        float cry=Ease((t-240)/320)*(1-Ease((t-1970)/390));
        var head=cue.Gesture switch
        {
            "angry"=>new HeadGesture(.18f,-.42f,-4,.85f),
            "rage"=>new HeadGesture(.09f,-.57f,2.2f*beat,1),
            "tremble"=>new HeadGesture(.04f*beat,-.34f,2.3f*beat,.9f),
            "sulk"=>new HeadGesture(-.85f,.14f,-8,.38f),
            "blank"=>new HeadGesture(.31f,-.15f,8,.12f),
            "scream"=>new HeadGesture(.17f,.86f*cry-.12f,2*beat*cry,.72f*cry),
            "stomp"=>new HeadGesture(.12f,-.42f,3*beat,.78f),
            "cool"=>new HeadGesture(0,-.44f,1,.55f).Scale(1-Ease((t-400)/1500)),
            _=>default
        };
        pose=pose.TurnHead(head.Scale(hold));
        if(cue.Gesture is "tremble" or "rage")
        {
            float shake=(cue.Gesture=="rage"?9:6)*beat*hold;
            pose.local[2].X+=shake;
            pose.local[5].X+=shake*.5f;
            pose.local[6].Z+=4*beat*hold;pose.local[7].Z-=4*beat*hold;
            if(cue.Gesture=="rage")pose.shape[1]=Math.Max(pose.Fur,.95f*hold);
        }
        if(cue.Gesture=="stomp")
        {
            float step=MathF.Sin(t*.016f)*hold;
            pose.Stomp=step;
            pose.local[13].Y-=Math.Max(0,step)*53;
            pose.local[16].Y+=Math.Min(0,step)*53;
            pose.local[5].Y-=MathF.Abs(step)*11;
        }
        if(cue.Gesture=="scream")
        {
            pose.Cry=cry*(.93f+.07f*beat);
            pose.local[3].Y-=8*cry;
            pose.shape[3]=Math.Max(pose.Mouth,pose.Cry);
        }
        // A side sweep is only defined on a supported sitting body.
        if(cue.Tail!=""&&Drive=="rest"&&Peek==0&&Side<.15f&&Hang<.15f&&Dizzy<.15f)
        {
            pose.SideCurl=Ease((t-170)/540)*(1-Ease((t-2670)/530));
            pose.shape[5]*=1-pose.SideCurl;
        }
        return pose;
    }
}
