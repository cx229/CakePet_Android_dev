using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void CoffeeCheeks(List<PointF> rim,float prone)
    {
        // Round the lower face in head space. Keep the ear joins, pen breaks
        // and chin contact with the ground at their usual contour indices.
        PointF H(float x,float y)=>At(5,x,y);
        float chin=164-14*prone,center=15*pose.Side;
        var jaw=new Contour(rim[40]);
        jaw.To(H(188,-50),H(199,-19),H(199,20),11);
        jaw.To(H(199,65),H(173,99),H(134,123),9);
        jaw.To(H(95,147),H(center+48,chin),H(center,chin));
        jaw.To(H(center-48,chin),H(-95,147),H(-134,123));
        jaw.To(H(-173,99),H(-199,65),H(-199,20),9);
        jaw.To(H(-199,-19),H(-188,-50),rim[120],11);
        for(int i=1;i<80;i++)rim[40+i]=jaw.Points[i];

        ReadOnlySpan<float> tuft=[1,4,9,5,2];
        for(int i=0;i<tuft.Length;i++)
        {
            var delta=Vector2.TransformNormal(new Vector2(tuft[i],0),bones[5]);
            rim[51+i]=P(V(rim[51+i])+delta);
            rim[109-i]=P(V(rim[109-i])-delta);
        }
    }

    private void CoffeeEars(GraphicsPath skin)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var shadow=new SolidBrush(look.Mark);
        using var fold=Stroke(look.Mark,6);
        for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,(j==6?1:-1)*x,y);
            // Keep the gradient bounds non-degenerate even for a nearly
            // vertical, mirrored ear. Rotate the brush with the ear bone.
            using var shade=new LinearGradientBrush(new RectangleF(-90,-98,180,119),
                look.EarMain,look.EarSecond,LinearGradientMode.Vertical);
            var ear=bones[j];
            using var basis=new Matrix(ear.M11,ear.M12,ear.M21,ear.M22,ear.M31,ear.M32);
            shade.Transform=basis;
            g.FillPolygon(shade,new[]{E(-70,20),E(-54,-91),E(40,-91),E(88,12)});
            using var inside=new GraphicsPath();
            inside.AddBezier(E(1,-32),E(11,-24),E(22,-2),E(24,20));
            inside.AddLine(E(24,20),E(-10,5));
            inside.CloseFigure();
            g.FillPath(shadow,inside);
            g.DrawBezier(fold,E(0,-42),E(3,-29),E(1,-11),E(-10,5));
        }
        g.Restore(state);
    }

    private void CoffeeAccessories()
    {
        PointF H(float x,float y)=>At(5,x,y);
        using var whisker=Stroke(look.Line,5);
        if(look.Whiskers=="coffee")for(int s=-1;s<=1;s+=2)
            g.DrawBezier(whisker,H(s*177,54),H(s*191,49),H(s*205,48),H(s*221,51));
        if(!look.Shades)return;
        var state=g.Save();
        var head=bones[5];
        using var skull=new Matrix(head.M11,head.M12,head.M21,head.M22,head.M31,head.M32);
        g.MultiplyTransform(skull,MatrixOrder.Prepend);
        // The bridge sits between the ears. Leave space for the raised lids.
        g.TranslateTransform(0,-92-30*pose.Gaze-36*pose.HeadPitch);
        using var frame=Stroke(Color.FromArgb(39,20,42),8);
        using var lens=new SolidBrush(Color.FromArgb(64,48,68));
        using var glint=new SolidBrush(Color.FromArgb(160,91,120));
        g.DrawBezier(frame,-21,2,-10,-6,10,-6,21,2);
        for(int s=-1;s<=1;s+=2)
        {
            float x=s*55;
            g.FillEllipse(lens,x-40,-41,80,82);
            g.DrawEllipse(frame,x-40,-41,80,82);
            g.FillEllipse(glint,x+9,-27,19,21);
        }
        g.Restore(state);
    }

    // A round pink eye with a slight lift at the outer corner.
    private void CoffeeEye(int joint,float open,Brush iris,Brush pupil)
    {
        float sign=joint==8?-1:1;
        float h=55*open;
        PointF L(float x,float y)=>new(sign*x,y*h);
        using var eye=new GraphicsPath();
        eye.AddBezier(L(-52,0),L(-52,-.53f),L(-27,-.88f),L(5,-.94f));
        eye.AddBezier(L(5,-.94f),L(38,-1),L(52,-.71f),L(52,-.13f));
        eye.AddBezier(L(52,-.13f),L(52,.54f),L(30,1),L(0,1));
        eye.AddBezier(L(0,1),L(-30,1),L(-52,.55f),L(-52,0));
        g.FillPath(iris,eye);
        var state=g.Save();
        g.SetClip(eye,CombineMode.Intersect);
        float x=12*pose.Gaze-6*sign*pose.Hang;
        float y=-(.06f+.16f*pose.Gaze+.1f*pose.Hang)*h;
        var delta=OffsetEye(joint,Expression(joint,pose.Eyes));x+=delta.X;y+=delta.Y;
        float radius=pose.Eyes?.ForJoint(joint).Pupil??1,shine=pose.Eyes?.ForJoint(joint).Shine??1;
        g.FillEllipse(pupil,x-34*radius,y-.69f*h*radius,68*radius,1.38f*h*radius);
        using var gleam=new SolidBrush(look.Glint);
        g.FillEllipse(gleam,x+1,y-.44f*h,21*shine,21*open*shine);
        g.Restore(state);
        using var rim=Stroke(look.EyeLine,8);
        g.DrawPath(rim,eye);
        using var lash=Stroke(look.EyeLine,10);
        g.DrawBezier(lash,L(13,-.94f),L(34,-.94f),L(42,-.74f),L(55,-.85f));
    }

    private void CoffeeScarf()
    {
        float show=1-Math.Clamp(pose.Peek+pose.Flat+pose.Dizzy,0,1);
        // The loose ends fold up as the chest nears the ground.
        float room=Math.Clamp((976-At(5,0,138).Y)/144,0,1);
        if(show<=0||room<=.08f)return;
        var state=ProtectPaws();
        var head=bones[5];
        using var skull=new Matrix(head.M11,head.M12,head.M21,head.M22,head.M31,head.M32);
        g.MultiplyTransform(skull,MatrixOrder.Prepend);
        g.TranslateTransform(-60*pose.Side,138);
        g.RotateTransform(pose.CollarSwing);
        g.ScaleTransform(1-.23f*pose.Hang,Math.Min(room,1-.55f*pose.Hang-.25f*pose.Side));
        using var cloth=new SolidBrush(Fade(Color.FromArgb(48,40,45),show));
        using var edge=Stroke(Fade(Color.FromArgb(31,21,30),show),8);
        using var thread=Stroke(Fade(Color.FromArgb(244,220,203),show),4);
        var knot=g.Save();
        if(pose.Has("outing"))
        {
            // Wind lifts the loose end clear of the sign below the paws.
            g.TranslateTransform(-104,18);
            g.RotateTransform(23);
            g.ScaleTransform(.90f,.70f);
            g.TranslateTransform(104,-18);
        }
        g.TranslateTransform(-106,20);
        g.ScaleTransform(1-.58f*pose.Hang,1-.69f*pose.Hang);
        g.TranslateTransform(106,-20);
        using var ends=new GraphicsPath();
        ends.AddBezier(-96,9,-158,-5,-201,31,-207,57);
        ends.AddLine(-207,57,-177,54);
        ends.AddBezier(-177,54,-190,93,-157,130,-133,140);
        ends.AddBezier(-133,140,-132,81,-101,79,-96,9);
        g.FillPath(cloth,ends);
        g.DrawPath(edge,ends);
        g.DrawLine(thread,-165,24,-146,124);
        g.DrawLine(thread,-192,37,-123,78);
        g.Restore(knot);
        using var bib=new GraphicsPath();
        bib.AddBezier(-128,-45,-48,-32,70,-49,130,-47);
        bib.AddBezier(130,-47,118,14,63,66,21,83);
        bib.AddBezier(21,83,-60,69,-131,35,-128,-45);
        g.FillPath(cloth,bib);
        g.DrawPath(edge,bib);
        g.DrawBezier(edge,-82,19,-37,42,24,54,69,25);
        using var gold=new SolidBrush(Fade(Color.FromArgb(255,218,157),show));
        using var brass=Stroke(Fade(Color.FromArgb(159,95,65),show),6);
        using var pin=new GraphicsPath();
        pin.AddBezier(-124,3,-122,-5,-78,12,-72,23);
        pin.AddBezier(-72,23,-71,30,-102,57,-110,55);
        pin.AddBezier(-110,55,-119,54,-129,10,-124,3);
        g.FillPath(gold,pin);
        g.DrawPath(brass,pin);
        g.DrawBezier(brass,-121,22,-100,26,-94,29,-111,47);
        g.Restore(state);
    }
}
