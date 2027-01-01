using System.Drawing;

using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private static readonly Color TailBlue=Color.FromArgb(137,216,215);
    private static readonly Color CloudInk=Color.FromArgb(21,64,80);
    private static readonly Color SunGold=Color.FromArgb(255,224,122);
    private static readonly Color GoldEdge=Color.FromArgb(162,104,32);

    private void CrownHorns()
    {
        using var edge=Stroke(GoldEdge,6);
        using var band=Stroke(Color.FromArgb(185,158,118),5);
        for(int sign=-1;sign<=1;sign+=2)
        {
            PointF H(float x,float y)=>At(5,sign*(61+x)+18*pose.Yaw,y-92+pose.HeadPitch*6);
            using var horn=new GraphicsPath();
            horn.AddBezier(H(-15,2),H(-24,-18),H(1,-31),H(-11,-67));
            horn.AddLine(H(-11,-67),H(1,-61));
            horn.AddBezier(H(1,-61),H(5,-69),H(5,-78),H(4,-84));
            horn.AddBezier(H(4,-84),H(26,-66),H(13,-42),H(18,-31));
            horn.AddBezier(H(18,-31),H(27,-34),H(30,-41),H(34,-45));
            horn.AddBezier(H(34,-45),H(36,-22),H(26,-5),H(11,5));
            horn.CloseFigure();
            using var fill=new LinearGradientBrush(H(0,8),H(0,-86),Color.FromArgb(255,204,86),Color.FromArgb(255,245,172));
            g.FillPath(fill,horn);
            g.DrawLines(band,new[]{H(-14,-10),H(0,-20),H(14,0)});
            g.DrawLines(band,new[]{H(-9,0),H(-2,-7),H(4,2)});
            g.DrawPath(edge,horn);
        }
    }

    private void CloudEarring()
    {
        PointF E(float x,float y)=>At(7,38+x,y+11);
        using var edge=Stroke(CloudInk,6);
        using var metal=new SolidBrush(Color.FromArgb(82,163,178));
        using var light=Stroke(Color.FromArgb(255,240,176),4);
        using var hook=new GraphicsPath();
        hook.AddBezier(E(-16,-25),E(-21,-34),E(-14,-43),E(-8,-47));
        hook.AddLine(E(-8,-47),E(10,-13));
        hook.AddBezier(E(10,-13),E(15,-2),E(8,16),E(18,32));
        hook.AddBezier(E(18,32),E(2,39),E(-1,15),E(-8,8));
        hook.AddLine(E(-8,8),E(-16,15));
        hook.AddBezier(E(-16,15),E(-25,6),E(-23,-10),E(-19,-17));
        hook.AddLine(E(-19,-17),E(1,-12));
        hook.CloseFigure();
        g.FillPath(metal,hook);g.DrawPath(edge,hook);
        g.DrawBezier(light,E(-13,-6),E(3,-5),E(0,13),E(9,26));
    }

    private void TasselCollar(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(show<.02f)return;
        float side=pose.Has("outing")?0:Math.Clamp(pose.Side,0,1);
        int mid=80+(int)MathF.Round(9*side);
        var across=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-across.Y,across.X);
        var anchor=V(rim[mid]);
        float width=1-.30f*side-.20f*pose.Hang;
        float drop=Math.Min(1-.46f*side-.4f*pose.Hang,Math.Clamp((979-anchor.Y)/101,0,1));
        if(drop<.09f)return;
        var saved=ProtectPaws();
        PointF Q(float x,float y)=>P(anchor+across*(x*width)+down*(y*drop-.0012f*x*x));
        using var edge=Stroke(Fade(look.Line,show),6);
        using var fabric=new SolidBrush(Fade(Color.FromArgb(87,72,97),show));
        using var white=new SolidBrush(Fade(Color.White,show));
        using var teal=new SolidBrush(Fade(Color.FromArgb(111,187,190),show));
        using var band=new GraphicsPath();
        band.AddBezier(Q(-88,0),Q(-39,1),Q(39,1),Q(88,0));
        band.AddLine(Q(88,0),Q(84,27));
        band.AddBezier(Q(84,27),Q(36,28),Q(-36,28),Q(-84,27));
        band.CloseFigure();
        g.FillPath(fabric,band);
        g.FillPolygon(teal,new[]{Q(34,0),Q(88,0),Q(84,27),Q(16,27)});
        g.FillPolygon(white,new[]{Q(34,0),Q(59,0),Q(42,27),Q(16,27)});
        g.DrawPath(edge,band);
        // The clasp follows the neckline. Only the fabric below it swings.
        float offset=pose.Has("outing")?-34:25-25*side-24*pose.Hang;
        var clasp=V(Q(offset,21));
        float swing=(Math.Clamp(pose.CollarSwing,-24,24)+9-13*side)*MathF.PI/180;
        if(pose.Has("outing"))swing=-.24f;
        if(pose.Landing>=0)drop*=.49f;
        var axis=Vector2.Lerp(down,Vector2.UnitY,.64f);
        var fall=Vector2.TransformNormal(axis,Matrix3x2.CreateRotation(-swing));
        var normal=new Vector2(fall.Y,-fall.X);
        PointF T(float x,float y)=>P(clasp+normal*x*width+fall*(y*drop));
        using var fringe=new GraphicsPath();
        fringe.AddBezier(T(-4,21),T(-5,41),T(-15,58),T(-17,72));
        fringe.AddBezier(T(-17,72),T(-4,78),T(8,78),T(20,71));
        fringe.AddBezier(T(20,71),T(14,56),T(5,41),T(4,21));
        fringe.CloseFigure();
        using var silk=new LinearGradientBrush(T(0,18),T(0,83),Fade(Color.FromArgb(255,246,230),show),Fade(Color.FromArgb(228,77,91),show));
        using var thread=Stroke(Fade(Color.FromArgb(122,37,53),show),5);
        g.FillPath(silk,fringe);g.DrawPath(thread,fringe);
        g.DrawBezier(thread,T(0,40),T(0,54),T(4,62),T(5,73));
        using var gold=new SolidBrush(Fade(SunGold,show));
        using var trim=Stroke(Fade(GoldEdge,show),5);
        var buckle=new[]{T(-12,-6),T(0,-16),T(13,-6),T(8,3),T(14,11),T(0,23),T(-13,11),T(-8,3)};
        g.FillPolygon(gold,buckle);g.DrawPolygon(trim,buckle);
        g.FillEllipse(fabric,Box(T(0,-5),4,4));
        g.Restore(saved);
    }

    // Joint 13 supplies a local basis for every visible left forepaw. In a roll
    // the fingertip points away from the elbow, regardless of screen direction.
    private void GoldGuard(GraphicsPath skin,Func<float,float,PointF> point,float opacity,float edge)
    {
        var saved=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        PointF G(float x,float y)=>point(x,y+edge+.26f*x);
        using var gold=new SolidBrush(Fade(Color.FromArgb(255,226,143),opacity));
        using var hem=Stroke(Fade(Color.FromArgb(212,157,68),opacity),4);
        g.FillPolygon(gold,new[]{G(-82,0),G(82,0),G(82,155),G(-82,155)});
        g.DrawLine(hem,G(-82,1),G(82,1));
        g.Restore(saved);
    }

    // Coordinates are distances along the same sixty sections that form the
    // cat tail, plus the fraction across each section. No extra tail joints.
    private void CloudTail(List<PointF> a,List<PointF> b,List<PointF> cap,int begin,PointF[] shell,bool front)
    {
        using var blue=new SolidBrush(TailBlue);
        g.FillPolygon(blue,shell);
        var saved=g.Save();
        using var clip=new GraphicsPath();
        clip.AddPolygon(shell);
        g.SetClip(clip,CombineMode.Intersect);
        PointF S(int i,float t)=>Mix(a[Math.Clamp(i-begin,0,a.Count-1)],b[Math.Clamp(i-begin,0,b.Count-1)],t);
        // Use absolute sections of the tail, even when the lap hides its first
        // links. A single screen-space ramp would reverse on a curled tail.
        if(begin<49)
        {
            int first=Math.Max(begin,front?20:14);
            var stripe=new List<PointF>();
            for(int i=first;i<=49;i++)stripe.Add(S(i,1));
            for(int i=49;i>=first;i--)
            {
                float taper=Math.Clamp((i-31)/18f,0,1);
                float rise=Math.Clamp((i-(front?20:14))/12f,0,1);
                stripe.Add(S(i,1-.30f*(1-taper*taper)*rise));
            }
            using var pearl=new SolidBrush(Color.FromArgb(237,249,245));
            g.FillPolygon(pearl,stripe.ToArray());
        }

        FadeTailRoot(begin,S);
        // Gold is applied above the gradient and stays at full contrast.
        using var gold=new SolidBrush(SunGold);
        using var trim=Stroke(CloudInk,5);
        if(begin<31)
        {
            var diamond=new[]{S(30,.31f),S(34,.15f),S(38,.33f),S(34,.49f)};
            g.FillPolygon(gold,diamond);g.DrawPolygon(trim,diamond);
        }
        if(begin<=43)
        {
            // Two internal tongues of flame, tapered into the round end cap.
            using var flame=new GraphicsPath();
            flame.AddBezier(S(40,.54f),S(44,.43f),S(45,.25f),S(44,.14f));
            flame.AddBezier(S(44,.14f),S(48,.16f),S(49,.34f),S(52,.29f));
            flame.AddLine(S(52,.29f),S(51,.12f));
            flame.AddBezier(S(51,.12f),S(57,.19f),S(58,.48f),Mix(S(60,.46f),cap[10],.71f));
            flame.AddBezier(Mix(S(60,.46f),cap[10],.71f),S(60,.75f),S(55,.77f),S(53,.65f));
            flame.AddLine(S(53,.65f),S(55,.85f));
            flame.AddBezier(S(55,.85f),S(48,.84f),S(47,.55f),S(40,.54f));
            g.FillPath(gold,flame);g.DrawPath(trim,flame);
        }
        g.Restore(saved);
    }

    private void FadeTailRoot(int begin,Func<int,float,PointF> S)
    {
        // Fade the two coat colours together under a single veil of body fur.
        // Each span is one tail link. Butt the spans without antialiasing the
        // shared edges to avoid two translucent seams across a moving tail.
        if(begin<50)
        {


            Span<int> opacity=stackalloc int[]{255,255,220,123,32,0};
            var band=new PointF[22];
            for(int link=begin/10;link<5;link++)
            {
                int start=Math.Max(begin,link*10),end=10*(link+1);
                int count=end-start+1;
                for(int i=0;i<11;i++)
                {
                    band[i]=S(start+Math.Min(i,count-1),0);
                    band[21-i]=S(start+Math.Min(i,count-1),1);
                }
                int alpha=opacity[link+1]+(opacity[link]-opacity[link+1])*(end-start)/10;
                var from=S(start,.5f);var to=S(end,.5f);
                if(link==0||Vector2.DistanceSquared(V(from),V(to))<1)
                {
                    using var solid=new SolidBrush(Color.FromArgb(alpha,look.Fur));
                    g.FillPolygon(solid,band);
                    continue;
                }
                using var tint=new LinearGradientBrush(from,to,Color.FromArgb(alpha,look.Fur),
                    Color.FromArgb(opacity[link+1],look.Fur));
                g.FillPolygon(tint,band);
            }

        }
    }
}
