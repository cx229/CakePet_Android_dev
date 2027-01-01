using System.Drawing;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void BerryCake(PointF center,float degrees,float scale)
    {
        var state=g.Save();
        g.TranslateTransform(center.X,center.Y);
        g.RotateTransform(degrees);
        g.ScaleTransform(scale,scale);
        using var outline=Stroke(Color.FromArgb(97,46,69),10);
        using var edge=Stroke(Color.FromArgb(155,74,89),6);
        using var sponge=new SolidBrush(Color.FromArgb(255,210,140));
        using var jam=new SolidBrush(Color.FromArgb(210,55,90));
        using var cream=new SolidBrush(Color.FromArgb(255,249,232));
        using var icing=new SolidBrush(Color.FromArgb(255,190,208));
        using var leaf=new SolidBrush(Color.FromArgb(98,193,145));
        using var green=Stroke(Color.FromArgb(45,117,94),6);

        // Match the point of the slice to the approaching side of the mouth.
        var slice=new PointF[]{new(-143,-15),new(40,-75),new(134,-27),new(134,81),new(43,115),new(-143,74)};
        g.FillPolygon(sponge,slice);
        PointF[] Layer(int y,int h)=>[new(-143,y),new(43,y+39),new(134,y+6),
            new(134,y+h+6),new(43,y+39+h),new(-143,y+h)];
        g.FillPolygon(cream,Layer(13,30));
        g.FillPolygon(jam,Layer(21,14));
        g.DrawLine(edge,43,12,43,113);
        g.DrawPolygon(outline,slice);
        using var top=new GraphicsPath();
        top.AddLine(-143,-15,37,-83);
        top.AddBezier(37,-83,84,-81,120,-66,134,-27);
        top.AddLine(134,-27,134,2);
        top.AddBezier(134,2,96,6,113,27,72,23);
        top.AddBezier(72,23,34,60,25,17,-9,20);
        top.AddBezier(-9,20,-48,47,-47,3,-82,9);
        top.AddBezier(-82,9,-121,17,-151,0,-143,-15);
        g.FillPath(cream,top);g.DrawPath(outline,top);
        g.DrawLines(edge,new PointF[]{new(-134,-12),new(43,17),new(128,-22)});
        g.FillEllipse(icing,-50,-56,134,44);
        using var sprig=new GraphicsPath();
        sprig.AddBezier(28,-65,28,-115,61,-121,94,-118);
        sprig.AddBezier(94,-118,93,-87,74,-61,28,-65);
        g.FillPath(leaf,sprig);g.DrawPath(green,sprig);
        g.DrawLine(green,39,-73,71,-101);
        void Berry(int x,int y,int r)
        {
            g.FillEllipse(jam,x-r,y-r,2*r,2*r);
            g.DrawEllipse(outline,x-r,y-r,2*r,2*r);
            g.FillEllipse(cream,x-r/2,y-r/2,13,11);
        }
        Berry(4,-91,32);
        Berry(45,-55,32);
        Berry(-24,-45,28);
        g.Restore(state);
    }
}
