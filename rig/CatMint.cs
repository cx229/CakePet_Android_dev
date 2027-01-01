using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private static readonly Color Brass=Color.FromArgb(163,136,96);
    private static readonly Color PaleGold=Color.FromArgb(255,229,165);

    private void BicolorEye(int joint,float open,string style)
    {
        using var eyeShine=new SolidBrush(look.Glint);
        var state=g.Save();
        g.ScaleTransform(joint==8?1:-1,open);
        var settings=pose.Eyes?.ForJoint(joint);
        var offset=OffsetEye(joint,style);
        float x=(offset.X+15*pose.Gaze)*(joint==8?1:-1)+6*pose.Hang;
        float y=offset.Y-8*pose.Gaze;
        float size=settings?.Pupil??1,shine=settings?.Shine??1;
        using var rim=new GraphicsPath();
        rim.AddBezier(-51,-32,-30,-39,24,-36,50,-29);
        rim.AddBezier(50,-29,57,21,41,56,0,56);
        rim.AddBezier(0,56,-39,56,-54,20,-51,-32);
        g.FillPath(Brushes.White,rim);
        var clip=g.Save();
        g.SetClip(rim,CombineMode.Intersect);
        using var iris=new LinearGradientBrush(new PointF(0,y-45),new PointF(0,y+58),
            look.Gradient?look.IrisTop:look.Iris,look.Iris);
        if(look.Gradient)iris.InterpolationColors=new ColorBlend
        {
            Positions=[0,.39f,.54f,.69f,1],
            Colors=[look.IrisTop,look.IrisTop,Color.FromArgb(229,139,174),look.Iris,look.Iris]
        };
        g.FillEllipse(iris,Box(new(x+5,y+4),49*size,62*size));
        if(shine>0)g.FillEllipse(eyeShine,Box(new(x-19,y-14),10*shine,8*shine));
        g.Restore(clip);
        using var border=Stroke(look.EyeLine,5);
        using var lid=Stroke(look.Pupil,13);
        g.DrawPath(border,rim);
        g.DrawBezier(lid,-60,-28,-36,-41,23,-37,52,-29);
        g.Restore(state);
    }

    // The straps are cut by the actual cheek contour. Only the centre follows
    // the eye; lid tilt, blinking and pupil controls never deform the metalwork.
    private void StarPatch(List<PointF> rim)
    {
        var center=bones[9].Translation;
        PointF Q(float x,float y)=>P(center+Vector2.TransformNormal(new Vector2(x,y),bones[5]));
        var state=g.Save();
        using var skin=new GraphicsPath();
        skin.AddPolygon(rim.ToArray());
        g.SetClip(skin,CombineMode.Intersect);
        using var strap=Stroke(Color.FromArgb(154,143,122),10);
        using var seam=Stroke(Color.FromArgb(221,212,184),3);
        foreach(var pen in new[]{strap,seam})
        {
            g.DrawBezier(pen,Q(-47,-47),Q(-81,-98),Q(-104,-138),Q(-132,-215));
            g.DrawLine(pen,Q(53,-41),Q(185,-98));
            g.DrawLine(pen,Q(41,28),Q(161,104));
        }
        using var shield=new GraphicsPath();
        shield.AddBezier(Q(-68,-39),Q(-65,-67),Q(65,-67),Q(68,-39));
        shield.AddBezier(Q(68,-39),Q(68,4),Q(24,67),Q(0,68));
        shield.AddBezier(Q(0,68),Q(-24,67),Q(-68,4),Q(-68,-39));
        using var fill=new SolidBrush(Color.FromArgb(26,55,69));
        using var border=Stroke(Color.FromArgb(69,62,56),11);
        using var gold=Stroke(Color.FromArgb(204,181,137),6);
        using var glint=new SolidBrush(PaleGold);
        g.FillPath(fill,shield);
        g.DrawPath(border,shield);g.DrawPath(gold,shield);
        g.DrawPolygon(gold,new[]{Q(0,-40),Q(11,-14),Q(38,-4),Q(11,6),
            Q(0,35),Q(-11,6),Q(-38,-4),Q(-11,-14)});
        g.FillPolygon(glint,new[]{Q(0,-16),Q(8,-4),Q(0,8),Q(-8,-4)});
        g.Restore(state);
    }

    private void RubyDrop()
    {
        var hook=At(7,32,-15);
        var axis=Vector2.TransformNormal(new Vector2(.82f,1),bones[7]);
        var down=Unit(Vector2.Lerp(axis,Vector2.UnitY,.23f));
        down=Vector2.TransformNormal(down,Matrix3x2.CreateRotation(.009f*pose.CollarSwing));
        var across=new Vector2(down.Y,-down.X);
        PointF Q(float x,float y)=>P(V(hook)+across*x+down*y);
        using var metal=Stroke(Brass,7);
        using var rim=Stroke(Color.FromArgb(93,28,50),6);
        using var ruby=new SolidBrush(Color.FromArgb(197,9,67));
        using var facet=new SolidBrush(Color.FromArgb(255,101,141));
        g.DrawLine(metal,hook,Q(0,16));
        g.FillEllipse(new SolidBrush(Color.Cornsilk),Box(hook,5,5));
        var stone=new[]{Q(0,10),Q(16,30),Q(0,61),Q(-16,30)};
        g.FillPolygon(ruby,stone);g.DrawPolygon(rim,stone);
        g.FillPolygon(facet,new[]{Q(0,18),Q(0,36),Q(-9,30)});
    }

    private void StarCollar(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(show<=.02f)return;
        float side=pose.Has("outing")?0:Math.Clamp(pose.Side,0,1);
        int mid=80+(int)MathF.Round(9*side);
        var across=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-across.Y,across.X);
        var anchor=V(rim[mid]);
        float width=1-.23f*pose.Hang-.24f*side;
        float drop=Math.Min(1-.38f*pose.Hang-.42f*side,Math.Clamp((978-anchor.Y)/103,0,1));
        if(drop<.1f)return;
        var state=ProtectPaws();
        PointF Q(float x,float y)=>P(anchor+across*x*width+down*(y*drop-.0012f*x*x));
        using var cloth=new SolidBrush(Fade(Color.FromArgb(4,106,133),show));
        using var edge=Stroke(Fade(Color.FromArgb(9,58,76),show),6);
        using var trim=Stroke(Fade(Brass,show),6);
        using var light=new SolidBrush(Fade(PaleGold,show));
        foreach(int sign in new[]{-1,1})
        {
            var lapel=new[]{Q(0,2),Q(86*sign,0),Q(59*sign,49)};
            g.FillPolygon(cloth,lapel);g.DrawPolygon(edge,lapel);
        }
        var fall=Vector2.TransformNormal(down,Matrix3x2.CreateRotation(-.012f*pose.CollarSwing));
        PointF D(float x,float y)=>P(anchor+new Vector2(fall.Y,-fall.X)*x*width+fall*y*drop);
        g.DrawLine(trim,D(0,8),D(0,32));
        var star=new[]{D(0,26),D(12,48),D(34,57),D(13,68),D(0,96),D(-13,68),D(-34,57),D(-12,48)};
        g.FillPolygon(light,star);g.DrawPolygon(trim,star);
        using var gem=new SolidBrush(Fade(Color.FromArgb(7,179,203),show));
        var stone=new[]{D(0,41),D(14,58),D(0,78),D(-14,58)};
        g.FillPolygon(gem,stone);g.DrawPolygon(edge,stone);
        g.Restore(state);
    }

    // Use the full ribbon's section numbers, independent of how many
    // sections of the lap are behind the front paws.
    private void SeafoamTail(List<PointF> a,List<PointF> b,List<PointF> cap,int begin)
    {
        int start=Math.Max(0,36-begin),end=Math.Max(0,46-begin);
        using var tip=new SolidBrush(Color.FromArgb(156,200,197));
        g.FillPolygon(tip,a.Skip(end).Concat(cap).Concat(b.Skip(end).Reverse()).ToArray());
        if(end<=start)return;
        var p=Mix(a[start],b[start],.5f);
        var q=Mix(a[end],b[end],.5f);
        if(Vector2.DistanceSquared(V(p),V(q))<1)return;
        using var fade=new LinearGradientBrush(p,q,look.Fur,tip.Color);
        int n=end-start+1;
        g.FillPolygon(fade,a.GetRange(start,n).Concat(b.GetRange(start,n).AsEnumerable().Reverse()).ToArray());
    }

    private void BrassRing(List<PointF> a,List<PointF> b,int begin)
    {
        int start=Math.Max(0,46-begin),end=51-begin;
        if(end<=start)return;
        int count=end-start+1;
        var band=a.GetRange(start,count).Concat(b.GetRange(start,count).AsEnumerable().Reverse()).ToArray();
        using var gold=new SolidBrush(Color.FromArgb(193,170,136));
        using var trim=Stroke(Color.FromArgb(117,99,75),5);
        using var glint=Stroke(PaleGold,4);
        g.FillPolygon(gold,band);
        g.DrawLine(trim,a[start],b[start]);g.DrawLine(trim,a[end],b[end]);
        g.DrawLine(glint,Mix(a[start],b[start],.32f),Mix(a[end],b[end],.32f));
    }
}
