using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void CaramelFace(GraphicsPath skin)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        var bridge=(bones[8].Translation+bones[9].Translation)*.5f;
        PointF M(float x,float y)=>P(bridge+Vector2.TransformNormal(new Vector2(x,y),bones[5]));
        using var milk=new SolidBrush(look.Mark);
        using var bib=new GraphicsPath();
        bib.AddBezier(M(-326,119),M(-176,87),M(-58,-10),M(0,-10));
        bib.AddBezier(M(0,-10),M(58,-10),M(176,87),M(326,119));
        bib.AddLine(M(326,280),M(-326,280));
        bib.CloseFigure();
        g.FillPath(milk,bib);
        using var pink=new SolidBrush(Color.FromArgb(241,141,175));
        using var rose=Stroke(Color.FromArgb(196,93,136),4);
        for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            using var ear=new GraphicsPath();
            ear.AddBezier(E(-34,12),E(-28,-36),E(-18,-63),E(-5,-53));
            ear.AddBezier(E(-5,-53),E(6,-46),E(24,-15),E(30,-4));
            ear.AddBezier(E(30,-4),E(8,-6),E(-17,1),E(-34,12));
            g.FillPath(pink,ear);
            g.DrawLine(rose,E(-15,-20),E(-10,-7));
            g.DrawLine(rose,E(-4,-25),E(3,-11));
        }
        if(!look.March)for(int s=-1;s<=1;s+=2)g.DrawLine(rose,M(7*s,-43),M(5*s,-31));
        g.Restore(state);
    }

    private void CaramelWhiskers(List<PointF> rim)
    {
        if(pose.Fur>.25f)return;
        using var pen=Stroke(look.Line,5.5f);
        for(int s=-1;s<=1;s+=2)
        for(int row=-1;row<=1;row++)
        {
            var root=V(rim[s<0?109:51]);
            PointF W(float x,float y)=>P(root+Vector2.TransformNormal(new Vector2(s*x,y),bones[5]));
            g.DrawLine(pen,W(-8,16*row),W(row==0?26:21,23*row+2));
        }
    }

    private void CrimsonEye(int joint,float open,string style)
    {
        int sign=joint==8?-1:1;
        var saved=g.Save();
        g.ScaleTransform(sign,open);
        using var rim=new GraphicsPath();
        rim.AddBezier(-54,-23,-22,-28,14,-38,54,-42);
        rim.AddBezier(54,-42,65,9,42,53,1,54);
        rim.AddBezier(1,54,-37,55,-57,22,-54,-23);
        g.FillPath(Brushes.White,rim);
        var clip=g.Save();
        g.SetClip(rim,CombineMode.Intersect);
        var setting=pose.Eyes?.ForJoint(joint);
        var offset=OffsetEye(joint,style);
        float x=-7+sign*(offset.X+13*pose.Gaze)-4*pose.Hang,y=offset.Y-8*pose.Gaze;
        float size=setting?.Pupil??1,shine=setting?.Shine??1;
        using var iris=new GraphicsPath();
        iris.AddEllipse(Box(new(x,y),48*size,56*size));
        using var red=new LinearGradientBrush(new PointF(0,y-37),new PointF(0,y+51),
            look.Gradient?look.IrisTop:look.Iris,look.Iris);
        g.FillPath(red,iris);
        using var outline=Stroke(look.Line,5);
        g.DrawPath(outline,iris);
        g.SetClip(iris,CombineMode.Intersect);
        using var pupil=new SolidBrush(look.Pupil);
        g.FillEllipse(pupil,Box(new(x-2,y-8),19*size,29*size));
        if(shine>0)
        {
            using var glint=new SolidBrush(Color.FromArgb(255,242,230));
            g.FillEllipse(glint,Box(new(x-3,y-9),8*shine,13*shine));
        }
        g.Restore(clip);
        g.DrawPath(outline,rim);
        using var ink=new SolidBrush(look.Line);
        using var lid=new GraphicsPath();
        lid.AddBezier(-58,-24,-13,-43,29,-42,69,-58);
        lid.AddLine(69,-58,56,-31);
        lid.AddBezier(56,-31,22,-31,-30,-19,-58,-18);
        lid.CloseFigure();
        g.FillPath(ink,lid);
        g.Restore(saved);
    }

    // One large four-petal flower on the anatomical right. Keep its width
    // independent of ear scaling, and lift it when the eyes turn upwards.
    private void NightFlower()
    {
        var center=Mix(At(5,95,-100),At(7,-23,18),.49f);
        float scale=1-.14f*pose.Dizzy;
        PointF F(float x,float y)=>P(V(center)+Vector2.TransformNormal(
            new Vector2((x-.12f*y)*scale,(y+.12f*x)*scale-18*pose.Gaze),bones[5]));
        using var edge=Stroke(Color.FromArgb(33,14,38),6);
        using var violet=new LinearGradientBrush(F(0,-73),F(0,70),Color.FromArgb(30,19,40),Color.FromArgb(75,48,78));
        using var pearl=new SolidBrush(Color.FromArgb(255,241,255));
        for(int s=-1;s<=1;s+=2)
        for(int t=-1;t<=1;t+=2)
        {
            PointF Q(float x,float y)=>F(s*x,t*y);
            using var petal=new GraphicsPath();
            petal.AddBezier(Q(0,0),Q(-9,46),Q(16,55),Q(47,54));
            petal.AddLine(Q(47,54),Q(65,67));
            petal.AddLine(Q(65,67),Q(62,45));
            petal.AddBezier(Q(62,45),Q(77,9),Q(48,-7),Q(0,0));
            g.FillPath(violet,petal);g.DrawPath(edge,petal);
        }
        for(int s=-1;s<=1;s+=2)
        for(int t=-1;t<=1;t+=2)
        {
            PointF Q(float x,float y)=>F(s*x,t*y);
            using var spark=new GraphicsPath();
            spark.AddBezier(Q(-3,3),Q(3,21),Q(22,34),Q(27,23));
            spark.AddBezier(Q(27,23),Q(33,11),Q(11,-2),Q(3,-3));
            g.FillPath(pearl,spark);
        }
        g.FillEllipse(pearl,Box(F(0,0),8,8));
    }

    private void MoonHook()
    {
        PointF H(float x,float y)=>At(6,x-45,y+3);
        using var rim=Stroke(Color.FromArgb(73,16,45),13);
        using var ruby=Stroke(Color.FromArgb(213,27,62),7);
        foreach(var pen in new[]{rim,ruby})
        {
            g.DrawLine(pen,H(0,0),H(-17,19));
            g.DrawBezier(pen,H(-17,19),H(-48,11),H(-36,61),H(-14,40));
        }
        using var bead=new SolidBrush(Color.FromArgb(83,20,43));
        g.FillEllipse(bead,Box(H(0,0),9,9));
    }

    private void PetalCollar(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(show<.02f)return;
        float side=pose.Has("outing")?0:Math.Clamp(pose.Side,0,1);
        int mid=80+(int)MathF.Round(9*side);
        var axis=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-axis.Y,axis.X);
        var center=V(rim[mid]);
        float drop=Math.Min(1-.27f*pose.Hang-.28f*side,Math.Clamp((983-center.Y)/65,0,1));
        if(drop<.1f)return;
        var state=ProtectPaws();
        PointF C(float x,float y)=>P(center+axis*x*(1-.18f*pose.Hang-.2f*side)+down*(y*drop-.0012f*x*x));
        using var linen=new SolidBrush(Fade(Color.FromArgb(255,246,241),show));
        using var piping=Stroke(Fade(Color.FromArgb(159,74,105),show),5);
        for(int s=-1;s<=1;s+=2)
        {
            var collar=new[]{C(s*3,1),C(s*108,1),C(s*80,47),C(s*61,49)};
            g.FillPolygon(linen,collar);g.DrawPolygon(piping,collar);
        }
        PointF Q(float x,float y)=>C(x-64,y+22);
        using var ruby=new SolidBrush(Fade(Color.FromArgb(186,28,60),show));
        using var edge=Stroke(Fade(Color.FromArgb(67,16,43),show),6);
        using var thread=Stroke(Fade(Color.FromArgb(255,193,143),show),7);
        var pin=new[]{Q(-32,-3),Q(-18,-13),Q(-15,-26),Q(0,-23),Q(13,-31),Q(22,-15),
            Q(33,1),Q(21,10),Q(15,28),Q(0,24),Q(-13,31),Q(-22,14)};
        g.FillPolygon(ruby,pin);g.DrawPolygon(edge,pin);
        g.DrawLine(thread,Q(-11,-13),Q(11,13));g.DrawLine(thread,Q(13,-11),Q(-13,11));
        g.Restore(state);
    }

    // Keep the same bite point and tail width as the other fish. The two
    // silver leaves follow the fish while the X stays upright on screen.
    private void NightFish(float degrees)
    {
        using var edge=Stroke(Color.FromArgb(36,16,34),10);
        using var dark=new SolidBrush(Color.FromArgb(36,23,43));
        using var red=new SolidBrush(Color.FromArgb(229,30,63));
        using var silver=new SolidBrush(Color.FromArgb(255,223,237));
        using var tail=new GraphicsPath();
        tail.AddBezier(-137,-10,-180,-20,-215,-65,-247,-74);
        tail.AddBezier(-247,-74,-245,-40,-237,-22,-214,0);
        tail.AddBezier(-214,0,-237,24,-243,44,-246,74);
        tail.AddBezier(-246,74,-197,55,-170,19,-137,11);
        tail.CloseFigure();
        g.FillPath(dark,tail);g.DrawPath(edge,tail);
        for(int s=-1;s<=1;s+=2)
            g.FillPolygon(red,new PointF[]{new(-222,44*s),new(-193,6*s),new(-167,7*s)});
        using var body=new GraphicsPath();
        body.AddBezier(-157,-15,-50,-84,162,-94,238,-8);
        body.AddBezier(238,-8,253,37,94,72,-19,51);
        body.AddBezier(-19,51,-87,40,-126,23,-157,15);
        body.CloseFigure();
        using var glow=new LinearGradientBrush(new PointF(-162,0),new PointF(250,0),
            Color.FromArgb(31,20,39),Color.FromArgb(194,11,50));
        glow.InterpolationColors=new ColorBlend{
            Positions=[0,.36f,.61f,1],Colors=[dark.Color,Color.FromArgb(112,11,46),red.Color,Color.FromArgb(157,9,40)]};
        g.FillPath(glow,body);
        var state=g.Save();
        g.SetClip(body,CombineMode.Intersect);
        using var mantle=new GraphicsPath();
        mantle.AddBezier(-165,-4,-76,-3,-27,-55,44,-27);
        mantle.AddBezier(44,-27,90,-6,104,-47,166,-49);
        mantle.AddLine(166,-49,80,-110);mantle.AddLine(80,-110,-165,-80);
        g.FillPath(dark,mantle);
        using var leaf=new GraphicsPath();
        leaf.AddBezier(-105,17,-59,12,-23,-46,16,-15);
        leaf.AddBezier(16,-15,-21,-11,-44,27,-105,17);
        g.FillPath(silver,leaf);
        using var petal=new GraphicsPath();
        petal.AddBezier(-28,26,11,-12,42,15,73,1);
        petal.AddBezier(73,1,48,31,6,14,-28,26);
        g.FillPath(silver,petal);
        g.FillPolygon(silver,new PointF[]{new(95,-35),new(100,-21),new(112,-16),new(100,-12),
            new(95,3),new(90,-12),new(78,-16),new(90,-21)});
        g.Restore(state);
        g.DrawPath(edge,body);
        g.TranslateTransform(177,-6);g.RotateTransform(-degrees);
        using var cross=Stroke(Color.FromArgb(255,245,227),11);
        g.DrawLine(cross,-17,-17,17,17);g.DrawLine(cross,-17,17,17,-17);
    }
}
