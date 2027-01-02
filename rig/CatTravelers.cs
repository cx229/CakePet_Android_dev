using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void TravelerFace(GraphicsPath skin)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var mark=new SolidBrush(look.Mark);
        using var earFill=new SolidBrush(look.EarMain);
        using var earInk=Stroke(look.EarSecond,4);
        if(look.InnerEar is "xiao" or "wanderer")for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            using var inner=new GraphicsPath();
            inner.AddBezier(E(-38,18),E(-37,-15),E(-23,-56),E(-11,-56));
            inner.AddBezier(E(-11,-56),E(0,-55),E(27,-21),E(31,-8));
            inner.AddLine(E(31,-8),E(6,-9));
            inner.AddLine(E(6,-9),E(10,1));
            inner.CloseFigure();
            g.FillPath(earFill,inner);
            if(look.InnerEar=="wanderer")g.DrawBezier(earInk,E(-29,-25),E(-16,-24),E(-6,-17),E(2,-10));
        }
        var bridge=(bones[8].Translation+bones[9].Translation)*.5f;
        PointF M(float x,float y)=>P(bridge+Vector2.TransformNormal(new Vector2(x,y),bones[5]));
        if(look.Forehead=="gem")
        {
            using var gem=new SolidBrush(Color.FromArgb(201,181,248));
            g.FillPolygon(gem,new[]{M(0,-115),M(15,-87),M(0,-58),M(-15,-87)});
        }
        if(look.Whiskers=="xiao")
        {
            using var gleam=Stroke(look.Mark,5);
            for(int s=-1;s<=1;s+=2)
            {
                g.DrawLine(gleam,M(132*s,62),M(173*s,50));
                g.DrawLine(gleam,M(141*s,78),M(170*s,78));
            }
        }
        else if(look.Whiskers=="wanderer")
        {
            using var whisker=Stroke(look.Mark,4);
            for(int side=-1;side<=1;side+=2)
                for(int k=-1;k<=1;k++)
                    g.DrawLine(whisker,M(135*side,60+9*k),M(171*side,57+13*k));
        }
        if(look.Forehead=="zigzag")
        {
            using var edge=Stroke(look.Line,6);
            g.DrawLines(edge,new[]{M(-40,-117),M(-50,-61),M(0,-94),M(50,-61),M(40,-117)});
        }
        g.Restore(state);
    }

    private void JadeCurl()
    {
        PointF Q(float x,float y)=>Crown(x,-116+y*(1-.32f*pose.Dizzy));
        using var tuft=new GraphicsPath();
        tuft.AddBezier(Q(-8,1),Q(-45,-77),Q(39,-112),Q(72,-78));
        tuft.AddBezier(Q(72,-78),Q(26,-68),Q(5,-38),Q(9,1));
        using var edge=Stroke(look.Line,9);
        g.FillPath(fur,tuft);
        g.DrawPath(edge,tuft);
    }

    private void TravelerEye(int joint,float open,string style,Brush iris,Brush pupilInk)
    {
        bool amber=look.EyeStyle=="amber",round=look.EyeStyle=="storybook";
        int sign=joint==8?-1:1;
        var settings=pose.Eyes?.ForJoint(joint);
        var offset=OffsetEye(joint,style);
        float pupil=settings?.Pupil??1;
        float x=sign*(offset.X+13*pose.Gaze),y=offset.Y-8*pose.Gaze;
        var state=g.Save();
        g.ScaleTransform(sign,open);
        using var accent=new SolidBrush(look.EyeAccentColor);
        using var shape=new GraphicsPath();
        if(round)
        {
            g.FillEllipse(accent,16,-57,48,41);
            shape.AddEllipse(-53,-52,106,106);
        }
        else if(amber)
        {
            shape.AddBezier(-54,-31,-53,-41,31,-42,48,-41);
            shape.AddBezier(48,-41,66,-39,54,53,0,53);
            shape.AddBezier(0,53,-40,53,-59,10,-54,-31);
            using var flush=new GraphicsPath();
            flush.AddBezier(4,-39,42,-48,66,-48,66,-33);
            flush.AddBezier(66,-33,67,-6,58,24,34,40);
            g.FillPath(accent,flush);
        }
        else
        {
            g.FillEllipse(accent,22,-48,43,39);
            shape.AddLine(-53,-15,51,-39);
            shape.AddBezier(51,-39,65,10,42,49,0,49);
            shape.AddBezier(0,49,-36,49,-57,20,-53,-15);
        }
        g.FillPath(iris,shape);
        var mask=g.Save();
        g.SetClip(shape,CombineMode.Intersect);
        float rx=amber?38:round?39:43,ry=amber?60:round?39:48;
        y-=amber?13:round?4:8;
        g.FillEllipse(pupilInk,Box(new(x,y),rx*pupil,ry*pupil));
        if(amber&&(settings?.Shine??1)>0)
        {
            using var light=new SolidBrush(look.Glint);
            float r=8*(settings?.Shine??1);
            g.FillEllipse(light,Box(new(x-20*sign,y-9),r,r));
        }
        g.Restore(mask);
        if(!round)
        {
            using var edge=Stroke(look.EyeLine,amber?4:5);
            if(amber)g.DrawPath(edge,shape);
            else g.DrawLine(edge,-53,-15,51,-39);
        }
        g.Restore(state);
    }

    private void RingEye(float open)
    {
        using var rim=Stroke(look.EyeLine,9);
        using var fill=new SolidBrush(look.Iris);
        var ring=Box(PointF.Empty,47,47*open);
        g.FillEllipse(fill,ring);
        g.DrawEllipse(rim,ring);
    }

    private void SilkHat()
    {
        float tuck=pose.CurledUp?1:pose.Dizzy;
        PointF H(float x,float y)=>Crown(x-14+.08f*y,-120-.08f*x+y*(1-.33f*tuck));
        using var edge=Stroke(Color.FromArgb(27,25,38),7);
        using var silk=new SolidBrush(Color.FromArgb(10,9,15));
        using var top=new GraphicsPath();
        top.AddBezier(H(-57,0),H(-55,-33),H(-66,-73),H(-67,-93));
        top.AddBezier(H(-67,-93),H(-44,-106),H(34,-107),H(67,-92));
        top.AddLine(H(67,-92),H(56,0));
        top.CloseFigure();
        g.FillPath(silk,top);g.DrawPath(edge,top);
        g.FillPolygon(Brushes.White,new[]{H(-54,-30),H(54,-30),H(52,-9),H(-54,-9)});
        using var brim=new GraphicsPath();
        brim.AddBezier(H(-89,0),H(-80,-20),H(83,-20),H(89,0));
        brim.AddBezier(H(89,0),H(86,14),H(-83,14),H(-89,0));
        g.FillPath(silk,brim);g.DrawPath(edge,brim);
    }

    private void TravelerCharm(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(show<.03f)return;
        float side=pose.Has("outing")?0:Math.Clamp(pose.Side,0,1);
        int mid=80+(int)MathF.Round(9*side);
        var axis=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-axis.Y,axis.X);
        var center=V(rim[mid]);
        float drop=Math.Min(1-.3f*pose.Hang-.3f*side,Math.Clamp((982-center.Y)/84,0,1));
        if(drop<.1f)return;
        var state=ProtectPaws();
        PointF Q(float x,float y)=>P(center+axis*x*(1-.15f*pose.Hang-.23f*side)+down*(y*drop-.0011f*x*x));
        using var outline=Stroke(Fade(look.Line,show),5);
        using var pearl=new SolidBrush(Fade(Color.FromArgb(255,248,233),show));
        using var rose=new SolidBrush(Fade(Color.FromArgb(255,187,189),show));
        using var gold=new SolidBrush(Fade(Color.FromArgb(241,198,122),show));
        if(look.WindCharm)
        {
            using var band=Stroke(Fade(Color.FromArgb(93,214,202),show),20);
            using var trim=Stroke(gold.Color,10);
            g.DrawBezier(band,Q(-104,9),Q(-55,18),Q(55,18),Q(104,9));
            for(int s=-1;s<=1;s+=2)g.DrawLine(trim,Q(57*s,9),Q(45*s,21));
            g.DrawPolygon(trim,new[]{Q(0,21),Q(21,42),Q(16,59),Q(-16,59),Q(-21,42)});
            g.FillPolygon(gold,new[]{Q(-22,58),Q(22,58),Q(0,81)});
            var bar=new[]{Q(-32,54),Q(32,54),Q(32,66),Q(-32,66)};
            g.FillPolygon(gold,bar);g.DrawPolygon(outline,bar);
        }
        else if(look.KnotCharm)
        {
            using var cord=Stroke(Fade(Color.FromArgb(166,42,61),show),8);
            for(int s=-1;s<=1;s+=2)
            {
                g.DrawLine(cord,Q(68*s,1),Q(0,23));
                g.DrawBezier(cord,Q(0,19),Q(68*s,8),Q(52*s,74),Q(0,32));
            }
            var feather=new[]{Q(0,30),Q(15,51),Q(8,55),Q(14,60),Q(0,86),Q(-14,59),Q(-8,56),Q(-14,52)};
            g.FillPolygon(gold,feather);g.DrawPolygon(outline,feather);
            var bead=Box(Q(0,23),20,20*drop);
            g.FillEllipse(pearl,bead);g.DrawEllipse(outline,bead);
        }
        else
        {
            for(int s=-1;s<=1;s+=2)
            {
                for(int k=1;k<=4;k++)
                {
                    var bead=Box(Q(s*(24+19*k),25-4*k),k==1?15:9,k==1?15:9);
                    g.FillEllipse(k==1?rose:pearl,bead);
                    g.DrawEllipse(outline,bead);
                }
                var pendant=new[]{Q(43*s,37),Q(62*s,75),Q(34*s,80)};
                g.FillPolygon(rose,pendant);g.DrawPolygon(outline,pendant);
            }
            var stone=new[]{Q(0,4),Q(21,33),Q(0,82),Q(-21,33)};
            g.FillPolygon(pearl,stone);
            g.DrawPolygon(outline,stone);
            g.FillPolygon(rose,new[]{Q(0,16),Q(13,33),Q(0,62)});
        }
        g.Restore(state);
    }

    private void TravelerTail(List<PointF> a,List<PointF> b,PointF[] shell)
    {
        var save=g.Save();
        using var clip=new GraphicsPath();
        clip.AddPolygon(shell);
        g.SetClip(clip,CombineMode.Intersect);
        if(look.JadeStreak)
        {
            var under=new List<PointF>(b);
            for(int k=b.Count-1;k>=0;k--)
                under.Add(Mix(b[k],a[k],.32f*MathF.Sin(MathF.PI*k/(b.Count-1))));
            using var jade=new SolidBrush(look.Mark);
            g.FillPolygon(jade,under.ToArray());
        }
        else
        {
            var start=Mix(a[Math.Max(0,a.Count-28)],b[Math.Max(0,b.Count-28)],.5f);
            var tip=Mix(a[^1],b[^1],.5f);
            if(Vector2.DistanceSquared(V(start),V(tip))>1)
            {
                using var shadow=new LinearGradientBrush(start,tip,Color.Transparent,look.StripeTip);
                var section=a.TakeLast(28).Concat(shell.Skip(a.Count).Take(shell.Length-a.Count-b.Count)).Concat(b.TakeLast(28).Reverse());
                g.FillPolygon(shadow,section.ToArray());
            }
        }
        g.Restore(save);
    }
}
