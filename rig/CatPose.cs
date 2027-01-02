using System.Numerics;
using System.Text.Json;

namespace CakePet.Core;

// cat/1 defines the skeleton once. Clips own only local channels and prop cues.
public sealed partial class CatPose
{
    public const string Renderer="baisu/2";
    private static readonly string[] Names="重心 骨盆 脊柱 胸口 颈部 头 左耳 右耳 左眼 右眼 下颌 左肩 左肘 左前爪 右肩 右肘 右前爪 左髋 左膝 左后爪 右髋 右膝 右后爪 尾根 尾一 尾二 尾三 尾四 尾五 尾尖".Split(' ');
    private static readonly int[] Parents=[-1,0,1,2,3,4,5,5,5,5,5,3,11,12,3,14,15,1,17,18,1,20,21,1,23,24,25,26,27,28];
    public static int Parent(int index)=>Parents[index];
    public static int Count=>Names.Length;
    private Vector3[] local=new Vector3[Count];
    private float[] shape=new float[14];
    public Vector3 Joint(int index)=>local[index];
    public CatLayer[] Layers {get;private set;}=[];
    internal CatPose BlendProps(CatPose source,float amount)
    {
        var sample=(CatPose)MemberwiseClone();
        sample.Layers=CatLayer.Blend(source.Layers,Layers,amount);
        return sample;
    }
    public bool HasBody {get;private init;}=true;
    public bool Has(string kind)=>Array.Exists(Layers,l=>l.Kind==kind);
    public string Mode {get;private set;}="";
    public long Elapsed {get;private set;}
    public CatPose Timed(string mode,long elapsed)
    {
        var sample=(CatPose)MemberwiseClone();
        sample.Mode=mode;
        sample.Elapsed=Math.Max(0,elapsed);
        if(mode=="落地"&&Side>.95f&&MathF.Abs(Reach-.3f)<.01f)sample.FoldLegs();
        return sample;
    }
    public float Landing {get;private set;}=-1;
    private void FoldLegs()
    {
        float t=Landing=Math.Clamp((.93f-Squash)/.14f,0,1);
        local=(Vector3[])local.Clone();
        shape=(float[])shape.Clone();
        shape[6]=.98f-.08f*t;
        local[1].Y=4+52*t;
        local[3].Y=8+6*t;
        local[5].Y=-30-7*t;
        // Place all four soles against the same plane. Bend the elbows
        // and hocks rather than shrinking the feet with the abdomen.
        void Plant(int j,float x,float y,float bend)
        {
            var joint=local[0]+local[1]+local[j-2];
            if(j<17)joint+=local[2]+local[3];
            var delta=new Vector3(x,y,0)-joint;
            local[j-1]=new Vector3(delta.X*.43f+bend*t,delta.Y*.52f,0);
            local[j]=delta-local[j-1];
        }
        Plant(13,650+25*t,961,-38);
        Plant(16,782-19*t,959,-22);
        Plant(19,390-22*t,961,33);
        Plant(22,491,955-15*t,30);
    }

    // A leap is one continuous physical action. Avoid replaying the launch
    // on long flights. The landing reach starts only when the target is near.
    public CatPose Flight(float launch,float land)
    {
        if(Reach<=.3f||!HasBody)return this;
        float weight=Math.Clamp((Reach-.3f)/.7f,0,1);
        launch=Math.Clamp(launch,0,1)*weight;
        land=Math.Clamp(land,0,1)*weight;
        if(launch+land<.001f)return this;
        var result=(CatPose)MemberwiseClone();
        result.local=(Vector3[])local.Clone();
        void Move(int i,float x,float y,float r=0)=>result.local[i]+=new Vector3(x,y,r);
        Move(5,-12*launch,12*land,-7*launch+9*land);
        Move(12,-13*launch,12*land);
        Move(13,-12*launch+20*land,23*land);
        Move(16,13*land,38*land);
        Move(18,-16*launch,7*launch);
        Move(19,-25*launch+44*land,12*launch-15*land);
        Move(22,-18*launch+30*land,-13*land);
        Move(23,0,0,-12*launch+8*land);
        Move(26,0,0,-9*launch+9*land);
        return result;
    }
    // Reuse the resting skeleton for a grounded drink. The original catch
    // phases time each sip, without transferring the fish's recoil to the cat.
    public float Sip {get;private set;}
    public CatPose DrinkOnGround(CatPose prone)
    {
        var p=prone.Timed(Mode,Elapsed);
        p.local=(Vector3[])prone.local.Clone();
        float phase=0;
        foreach(var layer in Layers)if(layer.Kind=="catch")phase=layer.Phase;
        bool drinking=Has("catch");
        float nod=drinking?MathF.Sin(phase*MathF.PI):0;
        float lift=Has("recoil")?1:0;
        p.Sip=drinking?1:Has("pull")?.35f+.4f*Blink:lift*.28f;
        if(p.Sip<=0)return p;
        // Lift the chest with the neck so the jaw clears the upright jar.
        p.local[3]+=new Vector3(-18,-31,0);
        p.local[4]+=new Vector3(-14,-48,0);
        p.local[5]+=new Vector3(0,-22+10*nod-6*lift,-3+3*nod);
        p.local[6].Z-=9*nod;
        p.local[7].Z+=9*nod;
        p.local[23].Z+=6*p.Sip;
        p.local[26].Z+=9*nod;
        return p;
    }

    public bool Procedural=>Driven;
    public float TipFlex {get;private set;}
    public float CollarSwing {get;private set;}
    internal CatPose Swing(float baseAngle,float tipAngle,float phase)
    {
        float step=Driven?0:Side*(1-Flat)*(1-Reach)*(1-Dizzy);
        if(!HasBody||(Hang<=0&&step<=0))return this;
        var p=(CatPose)MemberwiseClone();
        p.local=(Vector3[])local.Clone();
        p.CollarSwing=Hang*baseAngle;
        p.TipFlex=Hang*(tipAngle-baseAngle)+step*6*MathF.Sin(phase-1.5f);
        // Phase travels from the root to the tip; the clock belongs to this pet.
        for(int j=23;j<29;j++)
        {
            float f=(j-23)/5f;
            p.local[j].Z+=step*((1.4f+2.6f*f)*MathF.Sin(phase-2.8f*f)
                +.13f*f*(tipAngle-baseAngle));
        }
        // The tail hangs along +Y. Rotate its base into the drag wake,
        // then let the distal links catch up with a softer reverse bend.
        p.local[23].Z+=Hang*baseAngle;
        p.local[25].Z+=Hang*(tipAngle-baseAngle)*.65f;
        p.local[27].Z-=Hang*tipAngle*.45f;
        p.local[28].Z-=Hang*(tipAngle*.38f+4);
        p.local[27].Z+=p.TipFlex*.48f;
        return p;
    }
    public float Blink=>shape[0];
    public float Fur=>shape[1];
    public float Gaze=>shape[2];
    public float Mouth=>shape[3];
    public float Chew {get;private set;}
    // A clip may reuse the same mouth key at different stages of a drink.
    public int SwallowStep {get;private set;}
    internal CatPose WithSwallow(int step)
    {
        var sample=(CatPose)MemberwiseClone();
        sample.SwallowStep=step;
        return sample;
    }
    public string? MealArt {get;private set;}
    public FoodPicture? MealPicture {get;private set;}
    public CatPose WithMeal(string art,FoodPicture? picture=null)
    {
        // The shared key and motor output stay pristine. This render-only
        // sample also bypasses the cache of poses shared by all instances.
        var sample=(CatPose)MemberwiseClone();
        sample.MealArt=art;sample.MealPicture=picture;
        return sample;
    }
    public float Dizzy=>shape[4];
    public float TailFront=>shape[5];
    public float Squash=>shape[6];
    public float Anger=>shape[7];
    public float Side=>shape[8];
    public float Peek=>shape[9];
    public float Hang=>shape[10];
    public float Flat=>shape[11];
    public float Reach=>shape[12];
    public float Yaw=>shape[13];
    private CatPose(){}
    public static bool IsCat(JsonElement model)=>model.TryGetProperty("renderer",out var id) && id.ValueEquals(Renderer);
    internal static bool Validate(JsonElement model)
    {
        if(!model.GetProperty("skeleton").ValueEquals("cat/1"))return false;
        var bones=model.GetProperty("bones");
        var rest=model.GetProperty("joints");
        if(bones.GetArrayLength()!=Count-1 || rest.EnumerateObject().Count()!=Count)return false;
        for(int i=1;i<Count;i++)
        {
            var bone=bones[i-1];
            if(!bone.GetProperty("from").ValueEquals(Names[Parent(i)]) || !bone.GetProperty("to").ValueEquals(Names[i]))return false;
        }
        foreach(var item in model.GetProperty("poses").EnumerateObject())
        {
            var p=item.Value;
            var sample=Read(p);
            if(sample.Drive.Length>0&&!sample.Driven||!float.IsFinite(sample.Phase))return false;
            if(!sample.HasBody)
            {
                if(sample.Layers.Length==0||sample.Layers.Any(l=>l.Mount!="场景"))return false;
                continue;
            }
            var offsets=p.GetProperty("joints");
            if(p.TryGetProperty("skin",out _) || p.TryGetProperty("visible",out _) ||
               offsets.EnumerateObject().Count()!=Count || Names.Any(n=>!offsets.TryGetProperty(n,out _)))return false;
            if(p.GetProperty("shape").GetArrayLength() is not (8 or 14))return false;
            if(sample.shape.Take(13).Any(n=>!float.IsFinite(n)||n<0||n>1.5f)||!float.IsFinite(sample.Yaw)||Math.Abs(sample.Yaw)>1||sample.Squash<.4f ||
                sample.local.Any(v=>Math.Abs(v.X)>4000||Math.Abs(v.Y)>4000||Math.Abs(v.Z)>3600))return false;
        }
        return true;
    }
    public static CatPose Read(JsonElement p)
    {
        var layers=CatLayer.Parse(p);
        if(layers.Any(l=>l.Kind=="box"))layers=[new("still","场景",0,1)];
        bool scene=p.TryGetProperty("scene",out var sceneFlag)?sceneFlag.ValueKind==JsonValueKind.True:
            layers.Any(l=>l.Kind is "wind" or "food" or "still");
        var result=new CatPose{Layers=layers,HasBody=!scene};
        if(scene)return result;
        if(p.TryGetProperty("chew",out var chew))
        {
            result.Chew=chew.GetSingle();
            if(!float.IsFinite(result.Chew)||Math.Abs(result.Chew)>1)throw new FormatException();
        }
        if(p.TryGetProperty("drive",out var drive))result.Drive=drive.GetString()??"";
        if(p.TryGetProperty("phase",out var phase))result.Phase=Math.Clamp(phase.GetSingle(),0,1);
        var offsets=p.GetProperty("joints");
        for(int i=0;i<Count;i++)
        {
            var v=offsets.GetProperty(Names[i]);
            result.local[i]=new Vector3(v[0].GetSingle(),v[1].GetSingle(),v[2].GetSingle());
        }
        if(p.GetProperty("shape").GetArrayLength() is not (8 or 14))throw new FormatException();
        if(p.TryGetProperty("contacts",out var contacts))
        {
            if(contacts.GetArrayLength()!=12)throw new FormatException("Four contacts per beat required");
            result.Contacts=new Vector2[12];
            int index=0;
            foreach(var pair in contacts.EnumerateArray())
            {
                var offset=new Vector2(pair[0].GetSingle(),pair[1].GetSingle());
                if(!float.IsFinite(offset.LengthSquared())||offset.LengthSquared()>4)throw new FormatException();
                result.Contacts[index++]=offset;
            }
        }
        int k=0;
        foreach(var n in p.GetProperty("shape").EnumerateArray())result.shape[k++]=n.GetSingle();
        if(k==8)
        {
            // Old custom rigs retain their authored joints. Estimate missing
            // perspective controls from spine extension and head position.
            var spine=result.local[2]+result.local[3];
            result.shape[8]=Math.Clamp((spine.X-90)/80,0,1);
            result.shape[9]=Math.Clamp((result.local[0].X-500)/80,0,1);
            result.shape[10]=Math.Clamp((420-result.local[0].Y)/170,0,1);
            result.shape[11]=Math.Clamp((1-result.Squash)*4,0,1)*result.Side;
            result.shape[13]=result.Side*.7f;
        }
        result.TurningJoy=result.Drive=="rest"&&result.Yaw!=0&&result.Has("joy");
        if(result.Drive=="rest"&&result.Has("pat")&&result.Peek==0)
        {
            // Keep the seated support and tail drive. Limit pressure to the
            // neck, crown and ears instead of compressing the whole face.
            result.local[4]=Vector3.Lerp(new(5.59f,-73.1f,0),result.local[4],.23f);
            result.local[5]=Vector3.Lerp(new(7.41f,-96.9f,0),result.local[5],.23f);
            result.local[5].Z*=1.8f;
            result.local[6].Z*=.55f;
            result.local[7].Z*=.55f;
            result.shape[6]=1-(1-result.shape[6])*.15f;
            ReadOnlySpan<float> restAngles=[110,-81,-26,-3,-4,0,0];
            for(int j=23;j<=29;j++)result.local[j].Z=restAngles[j-23];
        }
        // Older rest keys for the two bristle cycles also key the neck and
        // ears. Lock them to the raised pose before the spring solver runs.
        if(result.Drive=="rest"&&result.Fur>.99f)
        {
            result.local[4]=new(5.59f,-77.4f,0);
            result.local[5]=new(7.41f,-102.6f,0);
            result.local[6].Z=-3;
            result.local[7].Z=3;
        }
        if(result.Has("wait")||result.Has("pat")&&result.Peek>.99f)
        {
            // Keep the ears in skull space. Convert the original compressed
            // pose to a rigid tilt about the same chin contact point.
            result.local[6]=new(-123,-119,0);
            result.local[7]=new(123,-119,0);
            if(result.Peek>.99f&&result.Has("pat"))
            {
                ref var head=ref result.local[5];
                Vector3 Chin(float degrees,float scale)
                {
                    float angle=degrees*MathF.PI/180;
                    return new Vector3(-MathF.Sin(angle),MathF.Cos(angle),0)*(148*scale);
                }
                var support=Chin(head.Z,result.Squash);
                head.Z*=.55f;
                head+=support-Chin(head.Z,1);
                result.shape[6]=1;
            }
        }
        return result;
    }
    public CatPose Press(float weight)
    {
        var p=TargetCopy();
        p.local[5].Y+=29*weight;p.local[3].Y+=7*weight;
        p.local[6].Z-=8*weight;p.local[7].Z+=8*weight;
        p.shape[0]=Math.Max(Blink,.65f*weight);
        return p;
    }
    internal CatPose Pivot(float side)
    {
        var p=TargetCopy();
        float front=1-side;
        // Bring the spine through centre and gather the paws before swapping the far side.
        for(int i=1;i<=5;i++){p.local[i].X*=side;p.local[i].Z*=side;}
        p.local[5].Y+=front*(18-62*Side);
        p.local[10].X*=side;
        void Pair(int a,int b,float spread){
            float y=(local[a].Y+local[b].Y)*.5f;
            p.local[a]=Vector3.Lerp(local[a],new(-spread,y,0),front);
            p.local[b]=Vector3.Lerp(local[b],new(spread,y,0),front);
        }
        Pair(6,7,120);Pair(8,9,77);
        for(int i=11;i<=13;i++){Pair(i,i+3,i==11?64:0);Pair(i+6,i+9,i==11?103:0);}
        p.shape[8]*=side;p.shape[13]*=side;p.shape[5]*=side;
        p.local[23].X*=side;
        for(int i=23;i<=29;i++){
            var angle=i==23?-90f:0f;
            p.local[i].Z=angle+side*MathF.IEEERemainder(local[i].Z-angle,360);
        }
        return p;
    }
    internal CatPose EnterFrom(CatPose previous,float amount)
    {
        var key=Blend(previous,this,amount);
        var p=(CatPose)MemberwiseClone();
        p.local=key.local;p.shape=key.shape;
        return p;
    }
    internal static CatPose Blend(CatPose a,CatPose b,float t)
    {
        if(t<=0)return a;
        if(t>=1)return b;
        bool rolling=a.Dizzy>.98f&&b.Dizzy>.98f;
        float ease=rolling?t:t*t*(3-2*t);
        if(a.HasBody!=b.HasBody)return b;
        var pose=new CatPose{Layers=CatLayer.Blend(a.Layers,b.Layers,ease),HasBody=b.HasBody,Mode=b.Mode};
        if(!b.HasBody)return pose;
        pose.SwallowStep=b.SwallowStep;
        pose.Chew=a.Chew+(b.Chew-a.Chew)*ease;
        for(int i=0;i<Count;i++)
        {
            // Delay tail and ear response without extending the playback clock.
            float lag=i>=23?(i-23)*.045f:(i is 6 or 7) ? .08f:0;
            float u=Math.Max(0,(t-lag)/(1-lag));
            u=rolling?t:u*u*(3-2*u);
            var x=a.local[i];var y=b.local[i];
            float delta=(y.Z-x.Z)%360;
            if(delta>180)delta-=360;
            if(delta< -180)delta+=360;
            var v=Vector3.Lerp(x,y,u);
            v.Z=x.Z+u*delta;
            pose.local[i]=v;
        }
        for(int i=0;i<pose.shape.Length;i++)pose.shape[i]=a.shape[i]+ease*(b.shape[i]-a.shape[i]);
        return pose;
    }
}

// Owned by a single live pet or preview. Never put blended samples in shared caches.
public sealed class CatTransition
{
    private CatPose? from,goal,current,entry,lastPose;
    private long entryStart,turnStamp=-1;
    private float heading;
    public bool Turning {get;private set;}
    public CatPose Turn(CatPose pose,int requested,long now,out int facing)
    {
        if(turnStamp<0||now<turnStamp||now-turnStamp>500||!pose.HasBody||pose.Hang>.1f||
            pose.Reach>.1f||pose.Dizzy>.1f||pose.Peek>.1f||pose.Has("outing")||pose.Has("feed"))
            heading=requested;
        else{
            float delta=(now-turnStamp)/135f;
            heading+=Math.Clamp(requested-heading,-delta,delta);
        }
        turnStamp=now;Turning=heading!=requested;
        facing=heading<0?-1:1;
        float x=Math.Abs(heading);
        return Turning?pose.Pivot(x*x*(3-2*x)):pose;
    }
    private string? mode;
    private long started,modeStart;
    private int span;
    private readonly CatPose.Dynamics motor=new();
    private CatPose? eyeKey;
    private EyeExpression? lastEyes,priorEyes;
    private HeadGesture gesture,previousGesture;
    public bool Moving=>entry!=null||Turning||eyeKey?.Comic!=null||gesture!=default||mode is "摸头低落" or "摸头低落-探头" or "高兴-探头" or "吸引落空" or "吸引落空-探头"
        ||eyeKey?.HasEyeCues==true||eyeKey?.Eyes!=null||BodyMoving;
    private bool BodyMoving=>goal?.Driven==true?motor.Active||from!=null:goal!=current;
    private long lastTime=-1;
    private double lastX;
    private float swing,speed,tip,tipSpeed;
    public CatPose? Follow(CatPose? pose,double x,long now,int facing)
    {


        long elapsed=now-lastTime;
        double dx=x-lastX;
        if(lastTime<0||elapsed>160||elapsed<0||pose==null||(pose.Hang<=0&&pose.Side<=0))
            swing=speed=tip=tipSpeed=0;
        else if(elapsed>0)
        {
            float goalAngle=(float)Math.Clamp(dx*12/elapsed,-16,16);
            int count=(int)((elapsed+7)/8);
            float dt=elapsed*.001f/count;
            for(int k=0;k<count;k++)
            {
                speed+=((goalAngle-swing)*320-24*speed)*dt;
                swing+=speed*dt;
                tipSpeed+=((swing-tip)*155-15*tipSpeed)*dt;
                tip+=tipSpeed*dt;
            }
        }
        if(lastTime!=now){lastX=x;lastTime=now;}
        return pose?.Swing(swing*facing,tip*facing,(now%1100)*(2*MathF.PI/1100));
    }
    public static CatPose? ResolveFacing(RolePackage package,CatPose? key,string modeId,int facing)
    {
        // f003 chooses in screen space. Convert to the pre-mirror key exactly once.
        if(facing<0&&key?.Drive=="carry")
        {
            string opposite=modeId switch
            {
                "中速向左提起"=>"中速向右提起", "中速向右提起"=>"中速向左提起",
                "快速向左提起"=>"快速向右提起", "快速向右提起"=>"快速向左提起", _=>""
            };
            if(opposite!=""&&package.Modes.TryGetValue(opposite,out var alternate)
               &&package.CatAt(alternate.Frames[0]) is {Drive:"carry"} other)key=other;
        }
        return key;
    }
    public CatPose? Sample(CatPose? next,string id,int duration,long frameAge,long now,bool timed=false,long? modeAge=null)
    {
        if(next==null||!next.HasBody||next.Has("outing")||next.Has("roll")||next.Reach>.25f||
            id is "探头中" or "落地" or "扒鱼" or "跳起"){
            lastPose=entry=null;
        }else if(mode!=id){
            // Carry the displayed skeleton across motor/keyframe changes, even across short keys.
            entry=lastPose!=null&&goal?.Drive!=next.Drive?lastPose:null;
            entryStart=now;
        }
        if(mode!=id||current==null)
        {
            modeStart=now-frameAge;
            previousGesture=gesture;
            gesture=default;
        }
        // A portrait is a single cacheable exposure, including any attached accessories.
        if(next?.Has("outing")==true)
        {
            // Do not carry an expression across a static portrait.
            eyeKey=null;priorEyes=lastEyes=null;
            mode=id;from=goal=current=next;return next;
        }
        bool variant=id is "探头中" or "生气" or "炸毛" or "扒鱼" or "落地" or "吸引落空" or "吸引落空-探头" or "摸头低落" or "摸头低落-探头";
        if(eyeKey!=next||mode!=id){priorEyes=lastEyes;eyeKey=next;}
        CatPose? Display(CatPose? pose)
        {
            if(pose==null||next==null){gesture=default;return pose;}
            gesture=HeadGesture.Sample(id,next,pose,modeAge??(now-modeStart),previousGesture);
            pose=pose.TurnHead(gesture);
            if(timed||variant)pose=pose.Timed(id,timed?now-modeStart:0);
            var display=next.SampleEyes(pose,frameAge,duration,priorEyes);
            lastEyes=display.Eyes;
            display=display.Perform(next.Comic,modeAge??(now-modeStart));
            if(entry!=null){
                float t=Math.Clamp((now-entryStart)/190f,0,1);
                if(t>=1)entry=null;else display=display.EnterFrom(entry,t);
            }
            lastPose=display.HasBody&&!display.Has("roll")&&display.Reach<.25f?display:null;
            return display;
        }
        if(next is {Driven:true})
        {
            if(goal?.Driven!=true)motor.Reset();
            // A seated feed can keep every joint still while the meal travels.
            // Advance the prop separately so it does not snap straight to the jaw.
            if(mode!=id||goal!=next)
                from=mode==id&&goal?.Has("feed")==true&&next.Has("feed")?goal:null;
            mode=id;goal=next;span=0;
            float age=Math.Clamp(frameAge/(float)Math.Max(1,duration),0,1);
            current=motor.Advance(next,age,now);
            if(from!=null)
            {
                float u=Math.Min(1,age/.72f);
                if(u>=1)from=null;
                else current=current.BlendProps(from,u*u*(3-2*u));
            }
            return Display(current);
        }
        // Enter the ledge from below and cut on takeoff and impact. A
        // cross-fade here would drag a seated body through the ledge or
        // interpolate between an inverted limb and a grounded one.
        if(next==null||current==null||current.Has("outing")||next.HasBody!=current.HasBody||!next.HasBody||
            (next.Comic?.Gesture=="boxNap"&&next.Reach>.3f)||
            (id=="探头中"&&mode!=id)||
            (id=="扒鱼"&&(mode!=id||next.Has("recoil")||current.Has("recoil"))))
        {
            mode=id;from=goal=current=next;return Display(current);
        }
        if(goal!=next||mode!=id)
        {
            bool change=mode!=id;
            // At a key boundary finish the time already consumed by the previous
            // key. An interrupt always departs from the last displayed sample.
            from=change?current:At(now-frameAge);
            started=change?now:now-frameAge;
            goal=next;
            span=id=="落地"?Math.Clamp(duration-6,18,65):next.Has("roll")?Math.Clamp(duration,16,60):change?135:Math.Clamp(duration-6,20,155);
        }
        mode=id;
        return Display(current=At(now));
    }
    private CatPose At(long now)=>from==goal || span==0 ? goal! :
        CatPose.Blend(from!,goal!,Math.Clamp((now-started)/(float)span,0,1));
}