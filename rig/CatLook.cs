using System.Drawing;
using System.Globalization;
using System.Numerics;
using System.Text.Json;
using CakePet.Core;

namespace CakePet.Windows.CursorRig;

internal readonly record struct CatLook(Color Fur,Color Line,Color Iris,Color Pupil,Color Mark,
    string Pattern,float Stroke,Color IrisTop,Color Pad,bool Gradient,bool WrapPaw,bool WrapTail,bool Pads,string Still,Color Mouth,string Food,bool Yuan,bool Nuomi,bool Bow,bool Snow,bool EarTag,Color Wrap,bool Wolf,bool Visor,
    bool Coffee,bool Shades,bool Scarf)
{
    public bool WolfLock {get;init;}
    public bool WolfEars {get;init;}
    public bool RoundFace {get;init;}
    public bool JadeCurl {get;init;}
    public bool Blush {get;init;}
    public bool Mole {get;init;}
    public string CheekFur {get;init;}
    public string Whiskers {get;init;}
    public string ChinStyle {get;init;}
    public Color ChinColor {get;init;}
    public bool CrownHorns {get;init;}
    public bool CloudEarring {get;init;}
    public bool TasselCollar {get;init;}
    public bool GoldGuard {get;init;}
    public bool DarkEars {get;init;}
    public bool BrushTail {get;init;}
    public bool WhiteTip {get;init;}
    public bool CloudTail {get;init;}
    public bool DragonHorns {get;init;}
    public bool JadeEars {get;init;}
    public bool JadeScales {get;init;}
    public bool JadeTail {get;init;}
    public bool Ranger {get;init;}
    public bool RangerHat {get;init;}
    public bool CrescentCollar {get;init;}
    public bool Robin {get;init;}
    public bool SongHalo {get;init;}
    public bool FeatherWings {get;init;}
    public bool StarCape {get;init;}
    public bool LilacTail {get;init;}
    public bool Mint {get;init;}
    public bool Trailblazer {get;init;}
    public bool TrailScarf {get;init;}
    public bool Xiao {get;init;}
    public bool Wanderer {get;init;}
    public bool Klein {get;init;}
    public bool JadeBeads {get;init;}
    public bool JadeStreak {get;init;}
    public bool WindCharm {get;init;}
    public bool TravelerPendant=>JadeBeads||KnotCharm||WindCharm;
    public bool KnotCharm {get;init;}
    public bool IndigoTail {get;init;}
    public bool SilkHat {get;init;}
    public bool March {get;init;}
    public bool IceFlower {get;init;}
    public bool Caramel {get;init;}
    public bool NightFlower {get;init;}
    public bool MoonHook {get;init;}
    public bool PetalCollar {get;init;}
    public string InnerEar {get;init;}
    public Color EarMain {get;init;}
    public Color EarSecond {get;init;}
    public bool CustomEar {get;init;}
    public static (string Main,string Second) EarPalette(string style,string mark,string fur,string line)=>style switch{
        "wolf"=>("A18FB9","758AC1"),"coffee"=>(mark,fur),
        "mint"=>("DAF7E0","ABDBCA"),"firefly"=>("DAF7E0","48959F"),
        "robin"=>("FFFFFF","F9D3E5"),"ranger"=>("9E9CAF","CA5060"),
        "pink"=>("F18DAF","C45D88"),"wanderer"=>(mark,"DB9DA3"),
        "xiao" or "trailblazer"=>(mark,line),_=>(fur,line)
    };
    public string Forehead {get;init;}
    public bool CheekGems {get;init;}
    public bool NoseLines {get;init;}
    public bool ChestPatch {get;init;}
    public Color ChestColor {get;init;}
    public string PawStyle {get;init;}
    public Color PawColor {get;init;}
    public bool TintedPaws=>PawStyle=="tint";
    public bool Socks=>PawStyle is "sock" or "striped";
    public string TipStyle {get;init;}
    public string MouthStyle {get;init;}
    public string OutingMouth {get;init;}
    public bool StarPatch {get;init;}
    public bool RubyDrop {get;init;}
    public bool StarCollar {get;init;}
    public bool BrassRing {get;init;}
    public bool SeafoamTail {get;init;}
    public bool Firefly {get;init;}
    public bool FireflyClip {get;init;}
    public bool GoldRibbon {get;init;}
    public bool Bell {get;init;}
    public bool Stars {get;init;}
    public bool FineStripes {get;init;}
    public bool SplitIris {get;init;}
    public Color Glint {get;init;}
    public Color StripeTip {get;init;}
    public Color EyeLine {get;init;}
    public Color EyeAccentColor {get;init;}
    public bool LightEars {get;init;}
    public bool GlowTail {get;init;}
    public Color EyeRim {get;init;}
    public string EyeStyle {get;init;}="";
    public string? FishArt=>Food switch {"黑酥"=>"黑酥","芝麻酥"=>"Food.Sesame","雪花酥"=>"Food.Snow",_=>null};
    // Keep the original food key for existing packs and explicit overrides.
    public bool MilkTea=>Food=="milk";
    public Color WrapSeam(bool tail)=>Wrap.ToArgb()==Color.White.ToArgb()
        ? (tail?Color.FromArgb(155,163,172):Color.FromArgb(160,162,164))
        : Color.FromArgb(Wrap.R*2/3,Wrap.G/2,Wrap.B/2);
    public Color Detail=>Snow?Color.FromArgb(160,160,162):Fur.GetBrightness()>.82f&&Line.R<12?Color.FromArgb(42,52,68):Line;
    public static CatLook Read(JsonElement form)
    {
        string Text(string key,string fallback)=>form.ValueKind==JsonValueKind.Object&&
            form.TryGetProperty(key,out var v)&&v.ValueKind==JsonValueKind.String?v.GetString()!:fallback;
        string preset=Text("preset",Text("still","白酥"));
        string food=CatTemplates.Food(form);
        Color Paint(string key)
        {
            string hex=Text(key,"").TrimStart('#');
            if(hex.Length!=6||!int.TryParse(hex,NumberStyles.HexNumber,CultureInfo.InvariantCulture,out var value))
                value=Convert.ToInt32(CatTemplates.Default(key,key=="mouthColor"?preset:null),16);
            return Color.FromArgb(value>>16,(value>>8)&255,value&255);
        }
        bool Flag(string key)=>form.ValueKind==JsonValueKind.Object&&form.TryGetProperty(key,out var v)&&v.ValueKind==JsonValueKind.True;
        float width=form.ValueKind==JsonValueKind.Object&&form.TryGetProperty("lineWidth",out var w)&&
            w.ValueKind==JsonValueKind.Number&&w.TryGetSingle(out float n)&&float.IsFinite(n)?Math.Clamp(n,.6f,1.6f):1;
        string face=Text("faceStyle","");
        bool Optional(string key,bool fallback)=>form.ValueKind==JsonValueKind.Object&&form.TryGetProperty(key,out var v)&&
            v.ValueKind is JsonValueKind.True or JsonValueKind.False?v.GetBoolean():fallback;
        string Trait(string key)=>Text(key,CatTemplates.FeatureDefault(key,face));
        var ear=EarPalette(Trait("innerEar"),Paint("markColor").Name[^6..],Paint("furColor").Name[^6..],Paint("outlineColor").Name[^6..]);
        Color Ear(string key,string fallback){
            string hex=Text(key,"").TrimStart('#');
            if(hex.Length!=6||!int.TryParse(hex,NumberStyles.HexNumber,CultureInfo.InvariantCulture,out int n))
                n=Convert.ToInt32(fallback,16);
            return Color.FromArgb(n>>16,(n>>8)&255,n&255);
        }
        string chin=Trait("chinStyle");
        bool fine=Text("pattern","")=="tabby"&&Text("stripeStyle",face=="wolf"?"fine":"wide")=="fine";
        string paws=Text("pawStyle",fine?"striped":CatTemplates.FeatureDefault("pawStyle",face));
        string eye=Text("eyeStyle",Text("faceStyle",""));
        string effect=Text("eyeFill",Flag("gradientEyes")?(Text("still","")=="芝麻酥"?"split":"gradient"):"solid");
        bool legacyBlack=preset=="黑酥"&&Text("eyeLineColor","")==""&&Text("furColor","")=="000000"
            &&Text("irisColor","")=="FFFFFF"&&Text("pupilColor","")=="050506";
        var gold=Color.FromArgb(246,189,67);
        return new(Paint("furColor"),Paint("outlineColor"),legacyBlack?gold:Paint("irisColor"),Paint("pupilColor"),
            Paint("markColor"),Text("pattern","plain"),11*width,Paint("irisTop"),Paint("padColor"),
            effect=="gradient",Flag("wrapPaw"),Flag("wrapTail"),Flag("pads"),
            Text("still","白酥") switch {"芝麻酥"=>"芝麻酥","元咪"=>"元咪","糯米团"=>"糯米团","雪花酥"=>"雪花酥","狼咪"=>"狼咪","咖啡喵"=>"咖啡喵","萤绒绒"=>"萤绒绒","月咪"=>"月咪","腾咪"=>"腾咪","薄荷猫"=>"薄荷猫","谐乐小喵"=>"谐乐小喵","不死途"=>"不死途","焦糖糕"=>"焦糖糕","冰糕"=>"冰糕","魈"=>"魈","流浪者"=>"流浪者","童话猫"=>"童话猫","星"=>"星","穹"=>"穹","克猫猫"=>"克猫猫",_=>"白酥"},Paint("mouthColor"),
            food,Text("faceStyle","")=="yuan",Text("faceStyle","") is "nuomi" or "yue" or "teng",Flag("bow"),
            Trait("detailStyle")=="gray",Flag("earTag"),Paint("wrapColor"),
            Text("faceStyle","")=="wolf",Flag("visor"),
            Text("faceStyle","")=="coffee",Flag("shades"),Flag("scarf")){
            EarMain=Ear("innerEarColor",ear.Main),EarSecond=Ear("innerEarAccentColor",ear.Second),
            CustomEar=Text("innerEarColor","").Length>0,InnerEar=Trait("innerEar"),Forehead=Trait("forehead"),
            CheekGems=Optional("cheekGems",face=="robin"),NoseLines=Optional("noseLines",face=="caramel"),
            ChestPatch=Trait("chestStyle")=="oval",
            ChestColor=Text("chestColor","")!=""?Paint("chestColor"):face=="mint"?Color.FromArgb(250,251,243):Color.White,
            PawStyle=paws,PawColor=Text("pawColor","")!=""?Paint("pawColor"):paws switch{
                "tint"=>Paint("markColor"),"striped"=>Paint("stripeTipColor"),_=>Color.FromArgb(242,234,249)},
            TipStyle=Trait("tipStyle"),MouthStyle=Trait("mouthStyle"),OutingMouth=Trait("outingMouth"),
            WolfLock=Optional("wolfLock",face=="wolf"),WolfEars=Trait("earShape")=="wolf",
            RoundFace=Trait("faceContour")=="round",CheekFur=Trait("cheekFur"),Whiskers=Trait("whiskers"),
            JadeCurl=Optional("jadeCurl",face=="xiao"),Blush=Optional("blush",face=="yuan"),Mole=Optional("mole",face=="yuan"),
            ChinStyle=chin,ChinColor=Text("chinColor","")!=""?Paint("chinColor"):chin switch{
                "oval"=>Color.FromArgb(242,234,249),"point" or "wide"=>Paint("markColor"),
                "arc" when face=="mint"=>Color.FromArgb(250,251,243),_=>Color.White},
            Trailblazer=Text("faceStyle","")=="trailblazer",TrailScarf=Flag("trailScarf"),
            Xiao=Text("faceStyle","")=="xiao",Wanderer=Text("faceStyle","")=="wanderer",Klein=Text("faceStyle","")=="klein",
            JadeBeads=Flag("jadeBeads"),JadeStreak=Flag("jadeStreak"),KnotCharm=Flag("knotCharm"),WindCharm=Flag("windCharm"),
            IndigoTail=Flag("indigoTail"),SilkHat=Flag("silkHat"),
            March=Text("faceStyle","")=="march",IceFlower=Flag("iceFlower"),
            Caramel=Text("faceStyle","")=="caramel",NightFlower=Flag("nightFlower"),
            MoonHook=Flag("moonHook"),PetalCollar=Flag("petalCollar"),
            Ranger=Text("faceStyle","")=="ranger",RangerHat=Flag("rangerHat"),CrescentCollar=Flag("crescentCollar"),
            Robin=Text("faceStyle","")=="robin",SongHalo=Flag("songHalo"),FeatherWings=Flag("featherWings"),
            StarCape=Flag("starCape"),LilacTail=Flag("lilacTail"),
            Mint=Text("faceStyle","")=="mint",StarPatch=Flag("starPatch"),RubyDrop=Flag("rubyDrop"),
            StarCollar=Flag("starCollar"),BrassRing=Flag("brassRing"),SeafoamTail=Flag("seafoamTail"),
            BrushTail=Flag("brushTail"),WhiteTip=Flag("whiteTip"),
            CrownHorns=Flag("crownHorns"),CloudEarring=Flag("cloudEarring"),
            TasselCollar=Flag("tasselCollar"),GoldGuard=Flag("goldGuard"),
            DarkEars=Flag("darkEars"),CloudTail=Flag("cloudTail"),
            DragonHorns=Flag("dragonHorns"),JadeEars=Flag("jadeEars"),
            JadeTail=Flag("jadeTail"),JadeScales=Flag("jadeScales"),
            Firefly=Text("faceStyle","")=="firefly",FireflyClip=Flag("fireflyClip"),GoldRibbon=Flag("goldRibbon"),
            EyeStyle=eye,
            EyeLine=legacyBlack?gold:Text("eyeLineColor","")!=""?Paint("eyeLineColor"):Paint("outlineColor"),
            EyeAccentColor=Text("eyeAccentColor","")!=""?Paint("eyeAccentColor"):Paint("markColor"),
            LightEars=form.ValueKind==JsonValueKind.Object&&form.TryGetProperty("lightEars",out _)?Flag("lightEars"):Text("faceStyle","")=="nuomi",
            GlowTail=form.ValueKind==JsonValueKind.Object&&form.TryGetProperty("glowTail",out _)?Flag("glowTail"):Text("faceStyle","")=="firefly",
            FineStripes=fine,
            SplitIris=effect=="split",
            StripeTip=Paint("stripeTipColor"),
            EyeRim=Text("eyeRimColor","")!=""?Paint("eyeRimColor"):Color.FromArgb(143,128,163),
            Glint=Text("highlightColor","")!=""?Paint("highlightColor"):eye=="wolf"?Color.FromArgb(114,199,225):eye=="crimson"?Color.FromArgb(255,242,230):Color.White,
            Bell=form.ValueKind==JsonValueKind.Object&&form.TryGetProperty("bell",out _)?Flag("bell"):Text("faceStyle","")=="yuan",
            Stars=form.ValueKind==JsonValueKind.Object&&form.TryGetProperty("stars",out _)?Flag("stars"):Text("faceStyle","")=="nuomi"
        };
    }
}

internal sealed partial class CatSurface
{
    private void PaintFaceDetails(GraphicsPath skin)
    {
        PaintChin(skin);
        switch(look.InnerEar)
        {
            case "plain" when look.CustomEar:
            case "trailblazer": TrailEars(skin);break;
            case "coffee": CoffeeEars(skin);break;
            case "wolf": WolfHeadColors(skin);break;
            case "mint": case "firefly": TintedFace(skin);break;
        }
        if(look.InnerEar=="robin"||look.CheekGems)RobinFace(skin);
        if(look.InnerEar=="ranger"||look.Forehead=="brows")RangerFace(skin);
        if(look.InnerEar=="pink"||look.NoseLines)CaramelFace(skin);
        if(look.InnerEar is "xiao" or "wanderer"||look.Forehead is "gem" or "zigzag"||
           look.Whiskers is "xiao" or "wanderer")TravelerFace(skin);
    }

    private void PaintChin(GraphicsPath skin)
    {
        if(look.ChinStyle=="none")return;
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var fill=new SolidBrush(look.ChinColor);
        var bridge=(bones[8].Translation+bones[9].Translation)*.5f;
        PointF M(float x,float y)=>look.ChinStyle is "arc" or "wave"
            ?At(10,x,y):P(bridge+Vector2.TransformNormal(new Vector2(x,y),bones[5]));
        if(look.ChinStyle=="oval")
        {
            // Only the crest follows the gaze. Close the upper half-ellipse
            // below the lowest chin so the face outline defines its bottom.
            var eyes=(pose.Joint(8)+pose.Joint(9))*.5f;
            const float baseY=160;
            float top=Math.Min(baseY-1,eyes.Y-6-36*Math.Clamp(pose.Gaze,0,1));
            var head=bones[5];
            using var skull=new Matrix(head.M11,head.M12,head.M21,head.M22,head.M31,head.M32);
            using var muzzle=new GraphicsPath();
            muzzle.AddArc(eyes.X-108,top,216,2*(baseY-top),180,180);
            muzzle.CloseFigure();
            muzzle.Transform(skull);
            g.FillPath(fill,muzzle);
        }
        else if(look.ChinStyle=="arc")
        {
            using var muzzle=new GraphicsPath();
            muzzle.AddBezier(M(-142,106),M(-105,24),M(-57,-20),M(0,-21));
            muzzle.AddBezier(M(0,-21),M(57,-20),M(105,24),M(142,106));
            muzzle.AddLine(M(142,106),M(0,185));
            muzzle.CloseFigure();
            g.FillPath(fill,muzzle);
        }
        else if(look.ChinStyle=="wave")
        {
            using var bib=new GraphicsPath();
            bib.AddBezier(M(-232,-21),M(-70,58),M(-60,-55),M(0,-55));
            bib.AddBezier(M(0,-55),M(60,-55),M(70,58),M(232,-21));
            bib.AddLine(M(232,140),M(-232,140));bib.CloseFigure();
            g.FillPath(fill,bib);
        }
        else if(look.ChinStyle=="wide")
        {
            using var bib=new GraphicsPath();
            bib.AddBezier(M(-326,119),M(-176,87),M(-58,-10),M(0,-10));
            bib.AddBezier(M(0,-10),M(58,-10),M(176,87),M(326,119));
            bib.AddLine(M(326,280),M(-326,280));
            bib.CloseFigure();
            g.FillPath(fill,bib);
        }
        else if(look.ChinStyle=="point")
        {
            g.FillPolygon(fill,new[]{M(-345,167),M(-6,-31),M(6,-31),M(345,167),M(345,300),M(-345,300)});
        }
        g.Restore(state);
    }

    // Paint inside the deformed contour. Head markings travel with the skull,
    // the saddle with the spine and the tail bands with the two ribbon edges.
    private void Coat(List<PointF> points,int joint)
    {
        using var skin=new GraphicsPath();
        skin.AddPolygon(points.ToArray());
        g.FillPath(fur,skin);
        if(joint==5&&pose.CurledUp)
        {
            // A buried muzzle has no visible face. In profile only the
            // crescent surrounding the near eye reaches the viewer.
            if(pose.RestStyle=="deepCoil")return;
            var saved=g.Save();
            using var cheek=new GraphicsPath();
            cheek.AddBezier(At(5,-168,-108),At(5,-40,-72),At(5,-7,48),At(5,-131,120));
            cheek.AddLine(At(5,-215,121),At(5,-215,-110));
            cheek.CloseFigure();
            g.SetClip(cheek,CombineMode.Intersect);
            PaintFaceDetails(skin);
            g.SetClip(skin,CombineMode.Intersect);
            using var mark=new SolidBrush(look.Mark);
            if(look.Pattern=="mask")g.FillEllipse(mark,Box(At(9),82,48));
            else if(look.Pattern=="spots")g.FillEllipse(mark,Box(At(5,-121,-67),47,58));
            else if(look.FineStripes||look.Pattern=="tabby")
            {
                using var stripe=Stroke(look.Mark,look.FineStripes?13:24);
                for(int n=0;n<3;n++)g.DrawLine(stripe,At(5,-158+32*n,-106),At(5,-135+32*n,-44));
            }
            g.Restore(saved);
            return;
        }
        if(joint==5)
        {
            PaintFaceDetails(skin);
            if(look.JadeEars)JadeEars(skin);
        }
        if(joint==2)
        {
            if(look.TintedPaws||look.ChestPatch)TintedBody(skin);
            if(look.JadeScales)JadeScales(skin);
        }
        if(look.FineStripes){FineStripes(skin,joint);return;}
        if(look.Pattern=="mask"&&joint==5)
        {
            var original=g.Save();
            g.SetClip(skin,CombineMode.Intersect);
            var head=bones[5];
            using var transform=new Matrix(head.M11,head.M12,head.M21,head.M22,head.M31,head.M32);
            using var shade=new SolidBrush(look.Mark);
            // Project the ellipse into head space using the two actual eye centres.
            Matrix3x2.Invert(head,out var inv);
            var a=Vector2.Transform(bones[8].Translation,inv);
            var b=Vector2.Transform(bones[9].Translation,inv);
            float radius=Math.Max(1,Math.Abs(b.X-a.X)*.5f);
            var center=(a+b)*.5f;
            using var mask=new GraphicsPath();
            mask.AddEllipse(center.X-radius,center.Y-48,2*radius,96);
            // Keep the clip and the ellipse in the same coordinate system.
            mask.Transform(transform);
            g.FillPath(shade,mask);
            g.Restore(original);
            return;
        }
        if(look.Pattern is not ("tabby" or "spots"))return;
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        var m=joint==2?BackFrame():bones[joint];
        using var local=new Matrix(m.M11,m.M12,m.M21,m.M22,m.M31,m.M32);
        g.MultiplyTransform(local,MatrixOrder.Prepend);
        using var brush=new SolidBrush(look.Mark);
        if(look.Pattern=="spots")
        {
            if(joint==5)g.FillEllipse(brush,-206,-215,146,177);
            else {g.FillEllipse(brush,-166,-125,125,136);g.FillEllipse(brush,-55,-76,57,52);}
        }
        else
        {
            for(int i=-1;i<=1;i++)
            {
                float x=i*(joint==5?51:90);
                float y=(joint==5?-59:-8)-Math.Abs(i)*20;
                using var stripe=new GraphicsPath();
                int w=joint==5?20:33;
                stripe.AddBezier(x-w,-215,x-w,-130,x-w,y,x,y);
                stripe.AddBezier(x,y,x+w,y,x+w,-130,x+w,-215);
                stripe.CloseFigure();
                g.FillPath(brush,stripe);
            }
        }
        g.Restore(state);
    }
}
