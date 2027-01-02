using System.Drawing;

using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void FireflyFace(GraphicsPath skin)
    {
        var saved=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var muzzle=new GraphicsPath();
        PointF M(float x,float y)=>At(10,x,y);
        muzzle.AddBezier(M(-142,106),M(-105,24),M(-57,-20),M(0,-21));
        muzzle.AddBezier(M(0,-21),M(57,-20),M(105,24),M(142,106));
        muzzle.AddLine(M(142,106),M(0,185));
        muzzle.CloseFigure();
        g.FillPath(Brushes.White,muzzle);
        using var accent=Stroke(Color.FromArgb(58,126,133),6);
        for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            using var tint=new LinearGradientBrush(E(0,-58),E(0,25),
                Color.FromArgb(218,247,224),Color.FromArgb(72,149,159));
            using var ear=new GraphicsPath();
            ear.AddBezier(E(-33,20),E(-30,-13),E(-18,-53),E(-6,-49));
            ear.AddBezier(E(-6,-49),E(5,-44),E(22,-21),E(30,-4));
            ear.AddBezier(E(30,-4),E(10,-14),E(10,-10),E(10,-2));
            ear.AddBezier(E(10,-2),E(-3,-11),E(-7,-8),E(-8,2));
            ear.AddBezier(E(-8,2),E(-19,0),E(-23,7),E(-33,20));
            g.FillPath(tint,ear);
            g.DrawBezier(accent,E(-6,-46),E(9,-37),E(18,-20),E(29,-4));
        }
        g.Restore(saved);
    }

    // The pink reflection is painted inside the open eye, so it blinks with the pupil.
    private void FireflyEye(int joint,float open,string style)
    {
        var saved=g.Save();
        g.ScaleTransform(1,open);
        using var rim=new GraphicsPath();
        rim.AddEllipse(-54,-62,108,124);
        using Brush blue=look.Gradient?new LinearGradientBrush(new PointF(0,-66),new PointF(0,66),look.IrisTop,look.Iris):new SolidBrush(look.Iris);
        using var gleam=new SolidBrush(look.Glint);
        g.FillPath(blue,rim);
        var clip=g.Save();
        g.SetClip(rim,CombineMode.Intersect);
        var settings=pose.Eyes?.ForJoint(joint);
        var offset=OffsetEye(joint,style);
        float x=offset.X+15*pose.Gaze+(joint==8?8:-8)*pose.Hang;
        float y=offset.Y-11*pose.Gaze-7*pose.Hang;
        float size=settings?.Pupil??1,glint=settings?.Shine??1;
        using var depth=new SolidBrush(Color.FromArgb(148,look.Pupil));
        using var rose=new SolidBrush(Color.FromArgb(255,174,198));
        g.FillEllipse(depth,Box(new(x,y-12),42*size,49*size));
        g.FillEllipse(rose,Box(new(x,y+44),24,12));
        if(glint>0)g.FillEllipse(gleam,Box(new(x-14,y-25),15*glint,15*glint));
        g.Restore(clip);
        using var border=Stroke(look.EyeLine,8);
        g.DrawPath(border,rim);
        g.Restore(saved);
    }

    private void FireflyClip()
    {
        // Fixed anatomical ear, mirrored only by the final view transform.
        PointF E(float x,float y)=>At(7,x+1,y+3);
        using var violet=new SolidBrush(Color.FromArgb(71,61,110));
        using var edge=Stroke(Color.FromArgb(38,33,66),6);
        using var aqua=new SolidBrush(Color.FromArgb(99,193,185));
        using var gold=new SolidBrush(Color.FromArgb(255,225,137));
        var ribbon=new[]{E(2,4),E(14,-1),E(40,27),E(27,29),E(21,42)};
        g.FillPolygon(violet,ribbon);
        g.DrawPolygon(edge,ribbon);
        for(int sign=-1;sign<=1;sign+=2)
        {
            PointF Q(float x,float y)=>E(sign*x,y+sign*3);
            using var loop=new GraphicsPath();
            loop.AddBezier(Q(0,-6),Q(41,-42),Q(55,-28),Q(43,13));
            loop.AddBezier(Q(43,13),Q(39,28),Q(17,19),Q(0,5));
            loop.CloseFigure();
            g.FillPath(violet,loop);
            using var fleck=new GraphicsPath();
            fleck.AddBezier(Q(6,5),Q(16,1),Q(37,1),Q(38,16));
            fleck.AddBezier(Q(38,16),Q(31,22),Q(15,13),Q(6,5));
            g.FillPath(aqua,fleck);
            g.DrawPath(edge,loop);
        }
        var knot=new[]{E(-9,-9),E(9,-9),E(9,10),E(-9,10)};
        g.FillPolygon(gold,knot);
        g.DrawPolygon(edge,knot);
    }

    private void GoldRibbon(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(show<=0)return;
        float profile=pose.Has("outing")?0:Math.Clamp(pose.Side,0,1);
        int mid=80+(int)MathF.Round(9*profile);
        var axis=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-axis.Y,axis.X);
        var center=V(rim[mid])+down*9;
        float drop=Math.Min(1-.36f*pose.Hang-.45f*profile,Math.Clamp((980-center.Y)/74,0,1));
        if(drop<.08f)return;
        PointF Q(float x,float y)=>P(center+axis*x*(1-.24f*pose.Hang-.22f*profile)+down*y*drop);
        using var cloth=new SolidBrush(Fade(Color.FromArgb(255,204,79),show));
        using var trim=Stroke(Fade(Color.FromArgb(174,116,37),show),6);
        using var light=Stroke(Fade(Color.FromArgb(255,244,186),show),6);
        for(int sign=-1;sign<=1;sign+=2)
        {
            PointF R(float x,float y)=>Q(x*sign,y);
            using var end=new GraphicsPath();
            end.AddBezier(R(0,3),R(25,11),R(45,22),R(42,64));
            end.AddBezier(R(42,64),R(12,58),R(-8,44),R(0,3));
            g.FillPath(cloth,end);g.DrawPath(trim,end);
            g.DrawLine(light,R(23,43),R(34,50));
            using var wing=new GraphicsPath();
            wing.AddBezier(R(3,-7),R(31,-9),R(69,-20),R(91,-20));
            wing.AddBezier(R(91,-20),R(87,18),R(59,38),R(4,9));
            wing.CloseFigure();
            g.FillPath(cloth,wing);g.DrawPath(trim,wing);
        }
        var knot=new[]{Q(0,-17),Q(15,1),Q(0,21),Q(-15,1)};
        g.FillPolygon(cloth,knot);g.DrawPolygon(trim,knot);
        g.DrawLine(light,Q(0,-4),Q(0,6));
    }

    // Tip colour is clipped to the actual skin, before the outline and the pads.
    private void MintTip(GraphicsPath skin,PointF center,float opacity=1)
    {
        var saved=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var mint=new SolidBrush(Fade(look.Mark,opacity));
        g.FillEllipse(mint,Box(center,49*paw,48*paw));
        g.Restore(saved);
    }

    private void FireflyBody(GraphicsPath skin)
    {
        if(pose.Has("outing")||pose.Peek>.1f||pose.Dizzy>.1f)return;
        var saved=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        if(!look.Xiao&&!look.Wanderer&&pose.Flat<.1f&&pose.Side<.4f)
        {
            var chest=Mix(At(2),At(3),.38f);
            g.FillEllipse(Brushes.White,Box(chest,64,97));
        }
        // Only paint toes that are part of this silhouette. The far hock
        // in a stride is a separate layer behind the abdomen.
        if(pose.Side>.1f||pose.Flat>.1f||Air>.1f||pose.Landing>=0||pose.Has("catch")||pose.Has("pull"))
        {
            MintTip(skin,B(19,0,19*paw));
            if(pose.Flat<.5f||pose.Has("catch")||pose.Has("pull"))
            {
                MintTip(skin,B(13,0,19*paw));
                MintTip(skin,B(16,0,19*paw));
            }
            if(pose.Has("catch")||pose.Has("pull"))MintTip(skin,B(22,0,19*paw));
        }
        g.Restore(saved);
    }

    private void MintTail(List<PointF> a,List<PointF> b,PointF[] shell)
    {
        var saved=g.Save();
        using var path=new GraphicsPath();
        path.AddPolygon(shell);
        g.SetClip(path,CombineMode.Intersect);
        var tip=Mix(a[^1],b[^1],.5f);
        int length=look.JadeTail?Math.Min(34,a.Count):Math.Min(15,a.Count);
        var start=Mix(a[^length],b[^length],.5f);
        if(look.JadeTail)tip=shell[shell.Length/2];
        if(Vector2.DistanceSquared(V(tip),V(start))>4)
        {
            using var tint=new LinearGradientBrush(start,tip,look.Fur,look.JadeTail?JadeTip:look.Mark);
            if(look.JadeTail)tint.InterpolationColors=new ColorBlend
            {
                Positions=[0,.32f,.72f,1],
                Colors=[look.Fur,Color.FromArgb(69,111,118),Color.FromArgb(103,204,195),JadeTip]
            };
            var end=a.TakeLast(length).Concat(shell.Skip(a.Count).Take(shell.Length-2*a.Count))
                .Concat(b.TakeLast(length).Reverse()).ToArray();
            g.FillPolygon(tint,end);
        }
        g.Restore(saved);
    }
}
