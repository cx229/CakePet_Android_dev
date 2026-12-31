using System.Drawing;

using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void CoffeeCheeks(List<PointF> rim)
    {
        // One point per cheek, on the same path as the face and its ink.
        ReadOnlySpan<float> tuft=[0,4,11,20,13,6,2,0];
        for(int i=0;i<tuft.Length;i++)
        {
            var delta=Vector2.TransformNormal(new Vector2(tuft[i],0),bones[5]);
            rim[52+i]=P(V(rim[52+i])+delta);
            rim[108-i]=P(V(rim[108-i])-delta);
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
                look.Mark,look.Fur,LinearGradientMode.Vertical);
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
        for(int s=-1;s<=1;s+=2)
            g.DrawBezier(whisker,H(s*175,78),H(s*194,71),H(s*213,72),H(s*231,77));
        if(!look.Shades)return;
        var state=g.Save();
        var head=bones[5];
        using var skull=new Matrix(head.M11,head.M12,head.M21,head.M22,head.M31,head.M32);
        g.MultiplyTransform(skull,MatrixOrder.Prepend);
        // The bridge sits between the ears. Leave space for the raised lids.
        g.TranslateTransform(0,-92-30*pose.Gaze);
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

    // Work in eye space. The wing follows the outer corner as the lid closes.
    private void CoffeeEye(int joint,float open)
    {
        float sign=joint==8?-1:1;
        float h=48*open;
        PointF L(float x,float y)=>new(sign*x,y*h);
        using var eye=new GraphicsPath();
        eye.AddBezier(L(-50,-.35f),L(-21,-1.08f),L(21,-1.23f),L(51,-.77f));
        eye.AddBezier(L(51,-.77f),L(59,.32f),L(28,1),L(-1,1));
        eye.AddBezier(L(-1,1),L(-33,1),L(-52,.45f),L(-50,-.35f));
        using var white=new SolidBrush(Color.FromArgb(255,231,238));
        using var iris=new SolidBrush(look.Iris);
        using var inner=new SolidBrush(look.IrisTop);
        using var pupil=new SolidBrush(look.Pupil);
        g.FillPath(white,eye);
        var state=g.Save();
        g.SetClip(eye,CombineMode.Intersect);
        float x=-5*sign+12*pose.Gaze-5*sign*pose.Hang;
        float y=-(.18f+.17f*pose.Gaze+.11f*pose.Hang)*h;
        g.FillEllipse(iris,x-48,y-1.12f*h,96,2.24f*h);
        g.FillEllipse(inner,x-38,y-.9f*h,76,1.8f*h);
        g.FillEllipse(pupil,x-29,y-.71f*h,58,1.42f*h);
        g.FillEllipse(Brushes.White,x-12,y-.29f*h,19,.43f*h);
        g.Restore(state);
        using var rim=Stroke(look.Line,5);
        g.DrawPath(rim,eye);
        using var lash=new GraphicsPath();
        lash.AddBezier(L(-53,-.29f),L(-24,-1.23f),L(23,-1.32f),L(47,-.99f));
        lash.AddLine(L(47,-.99f),L(63,-1.05f));
        lash.AddLine(L(63,-1.05f),L(50,-.36f));
        lash.AddBezier(L(50,-.36f),L(36,-.98f),L(-11,-1.03f),L(-53,-.29f));
        using var ink=new SolidBrush(look.Line);
        g.FillPath(ink,lash);
        using var brow=Stroke(look.Line,4);
        g.DrawBezier(brow,L(-33,-1.02f),L(-20,-1.21f),L(4,-1.4f),L(18,-1.38f));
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
