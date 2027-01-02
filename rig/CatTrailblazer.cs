using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void TrailEars(GraphicsPath skin)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var inside=new SolidBrush(look.EarMain);
        using var edge=Stroke(look.EarSecond,5);
        for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            using var ear=new GraphicsPath();
            ear.AddBezier(E(-40,20),E(-32,-18),E(-21,-49),E(-9,-56));
            ear.AddBezier(E(-9,-56),E(1,-50),E(17,-18),E(20,-5));
            ear.AddBezier(E(20,-5),E(1,0),E(-25,11),E(-40,20));
            g.FillPath(inside,ear);
            g.DrawBezier(edge,E(-9,-56),E(1,-50),E(17,-18),E(20,-5));
        }
        g.Restore(state);
    }

    // Positive local x always points to the outer corner. Keep the gaze in screen space.
    private void TrailEye(int joint,float open,string style,Brush iris,Brush pupil)
    {
        bool stelle=look.EyeStyle=="stelle";
        int sign=joint==8?-1:1;
        var spec=pose.Eyes?.ForJoint(joint);
        var offset=OffsetEye(joint,style);
        float x=sign*(offset.X+13*pose.Gaze)-(stelle?4:10);
        float y=offset.Y-8*pose.Gaze+(stelle?-5:6);
        float radius=(spec?.Pupil??1)*(stelle?45:46);
        float shine=(spec?.Shine??1)*(stelle?18:12);
        var state=g.Save();
        g.ScaleTransform(sign,open);
        using var shape=new GraphicsPath();
        if(stelle)
        {
            shape.AddEllipse(-57,-57,114,114);
            using var lash=new GraphicsPath();
            lash.AddBezier(-27,-52,5,-70,26,-52,54,-73);
            lash.AddBezier(54,-73,48,-48,58,-39,59,-10);
            lash.AddLine(59,-10,-27,-52);
            using var ink=new SolidBrush(look.EyeLine);
            g.FillPath(ink,lash);
        }
        else
        {
            shape.AddBezier(-56,-6,-53,-23,-2,-47,20,-48);
            shape.AddBezier(20,-48,43,-49,56,-28,56,-2);
            shape.AddBezier(56,-2,56,30,32,52,1,52);
            shape.AddBezier(1,52,-30,52,-59,26,-56,-6);
        }
        g.FillPath(iris,shape);
        var clip=g.Save();
        g.SetClip(shape,CombineMode.Intersect);
        g.FillEllipse(pupil,Box(new(x,y),radius,radius));
        if(shine>0)
        {
            using var gleam=new SolidBrush(look.Glint);
            g.FillEllipse(gleam,Box(new(x-12,y+(stelle?-13:14)),shine,shine));
        }
        g.Restore(clip);
        using var rim=Stroke(look.EyeLine,6);
        g.DrawPath(rim,shape);
        g.Restore(state);
    }

    private void TrailScarf(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy+pose.RestAmount/.62f,0,1);
        if(show<.03f)return;
        var center=V(rim[80]);
        var right=Unit(V(rim[76])-V(rim[84]));
        var down=new Vector2(-right.Y,right.X);
        var state=ProtectPaws();
        using var face=new GraphicsPath();
        face.AddPolygon(rim.ToArray());
        g.SetClip(face,CombineMode.Exclude);
        using var hem=Stroke(Fade(look.Line,show),6);
        using var cloth=new SolidBrush(Fade(Color.FromArgb(255,232,103),show));
        using var fold=Stroke(Fade(Color.FromArgb(199,132,53),show),4);
        bool outing=pose.Has("outing");
        float side=outing?0:Math.Clamp(pose.Side,0,1);
        float spread=outing?-.92f:1;
        PointF Q(float x,float y)=>P(center-right*(x*spread)+down*y);
        using var band=new GraphicsPath();
        band.AddBezier(Q(-137,-60),Q(-126,58),Q(119,33),Q(145,-57));
        band.AddLine(Q(145,-57),Q(-137,-60));
        g.FillPath(cloth,band);g.DrawPath(hem,band);

        // The knot follows the collar, but gravity stays vertical when the head tilts.
        float knotX=outing?-38:68-43*pose.Hang;
        var anchor=V(Q(knotX,3));
        float stride=Math.Clamp((pose.Joint(12).X+pose.Joint(13).X-63)/43,-1,1);
        float sway=side*(.22f+.12f*stride)+Math.Clamp(pose.CollarSwing,-20,20)*.014f;
        float length=outing?48:82-18*side;
        length=Math.Min(length,978-anchor.Y);
        if(length>8)
        {
            PointF D(float x,float t)=>P(anchor+new Vector2(-spread*x-sway*length*t*t,length*t));
            using var end=new GraphicsPath();
            end.AddBezier(D(-13,0),D(-6,.30f),D(11,.52f),D(1,1));
            end.AddLine(D(1,1),D(35,.87f));
            end.AddBezier(D(35,.87f),D(41,.56f),D(27,.18f),D(12,0));
            end.CloseFigure();
            g.FillPath(cloth,end);g.DrawPath(hem,end);
            g.DrawBezier(fold,D(6,.10f),D(12,.18f),D(14,.26f),D(15,.35f));
        }
        var knot=new[]{Q(knotX-22,-8),Q(knotX+9,-19),Q(knotX+21,12),Q(knotX-9,22)};
        g.FillPolygon(cloth,knot);g.DrawPolygon(fold,knot);
        g.Restore(state);
    }
}
