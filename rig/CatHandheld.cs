using System.Drawing;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // A full-width bite across the top of the console. Keep both controllers
    // visible and land the centre of the long edge at the moving jaw.
    private void FeedHandheld(PointF jaw,float t)
    {
        float u=t;
        float scale=.82f-.36f*u;
        float x=Math.Min(202,828-jaw.X)*(1-u*u);
        float y=(-324-165*pose.Peek)*(1-u)+(80*scale-7)*u;
        Handheld(Offset(jaw,x,y),-21*(1-u),scale);
    }

    private void Handheld(PointF center,float angle,float scale)
    {
        var state=g.Save();
        g.TranslateTransform(center.X,center.Y);
        g.RotateTransform(angle);
        g.ScaleTransform(scale,scale);
        if(look.Food=="冰糕")
        {
            MarchCamera();
            g.Restore(state);
            return;
        }
        using var body=new GraphicsPath();
        body.AddArc(-180,-80,76,76,180,90);
        body.AddArc(104,-80,76,76,270,90);
        body.AddArc(104,4,76,76,0,90);
        body.AddArc(-180,4,76,76,90,90);
        body.CloseFigure();
        using var shell=new SolidBrush(Color.FromArgb(61,55,77));
        using var blue=new SolidBrush(Color.FromArgb(91,165,245));
        using var pink=new SolidBrush(Color.FromArgb(250,108,137));
        using var dark=Stroke(Color.FromArgb(45,37,61),10);
        using var pawPrint=new SolidBrush(Color.FromArgb(253,241,249));
        g.FillPath(shell,body);
        var inside=g.Save();
        g.SetClip(body,CombineMode.Intersect);
        g.FillRectangle(blue,-181,-81,66,162);
        g.FillRectangle(pink,115,-81,66,162);
        g.DrawLine(dark,-115,-80,-115,80);
        g.DrawLine(dark,115,-80,115,80);
        g.Restore(inside);
        g.DrawPath(dark,body);
        g.FillEllipse(pawPrint,-26,-3,52,37);
        for(int j=0;j<4;j++)
            g.FillEllipse(pawPrint,-42+j*22,j is 0 or 3?-20:-37,18,21);
        g.Restore(state);
    }
}
