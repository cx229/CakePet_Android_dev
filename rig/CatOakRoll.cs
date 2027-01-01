using System.Drawing;


namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void FeedCake(PointF jaw,float t,bool berry)
    {
        float bite=Math.Clamp((t-.42f)/.58f,0,1);
        float scale=.82f-.47f*bite;
        float x=Math.Min(209,833-jaw.X)*(1-t*t);
        float y=(-310-175*pose.Peek)*(1-t)+(99*scale-11)*t;
        var center=Offset(jaw,x,y);
        if(berry)BerryCake(center,-18*(1-t),scale);
        else OakRoll(center,-24*(1-t),scale);
        if(bite>0&&pose.Mouth>=.2f)
        {
            using var lip=new GraphicsPath();
            LowerLip(lip);
            g.DrawPath(line,lip);
        }
    }

    private void OakRoll(PointF center,float degrees,float scale)
    {
        var saved=g.Save();
        g.TranslateTransform(center.X,center.Y);
        g.RotateTransform(degrees);
        g.ScaleTransform(scale,scale);
        using var crust=new SolidBrush(Color.FromArgb(166,88,50));
        using var crumb=new SolidBrush(Color.FromArgb(230,156,84));
        using var dark=Stroke(Color.FromArgb(87,47,36),11);
        using var grain=Stroke(Color.FromArgb(212,133,77),11);
        using var cream=Stroke(Color.FromArgb(255,241,204),16);
        using var loaf=new GraphicsPath();
        loaf.AddBezier(-65,-94,35,-116,153,-142,162,-27);
        loaf.AddBezier(162,-27,174,76,101,89,-57,112);
        loaf.CloseFigure();
        g.FillPath(crust,loaf);g.DrawPath(dark,loaf);
        g.DrawBezier(grain,-7,-60,28,-63,69,-79,103,-73);
        g.DrawBezier(grain,65,-14,89,-10,118,-15,136,-22);
        g.DrawBezier(grain,13,57,49,52,85,40,113,41);
        g.FillEllipse(crumb,-162,-94,195,206);
        g.DrawEllipse(dark,-162,-94,195,206);
        var swirl=new PointF[56];
        for(int i=0;i<swirl.Length;i++)
        {
            float a=i*.203f,r=5+1.38f*i;
            swirl[i]=new(-64+r*MathF.Cos(a),9+r*MathF.Sin(a));
        }
        g.DrawLines(cream,swirl);
        using var mint=new SolidBrush(Color.FromArgb(122,211,176));
        using var edge=Stroke(Color.FromArgb(47,103,84),7);
        for(int s=-1;s<=1;s+=2)
        {
            using var leaf=new GraphicsPath();
            leaf.AddBezier(31,-104,29+s*9,-145,30+s*34,-148,30+s*53,-144);
            leaf.AddBezier(30+s*53,-144,30+s*52,-120,30+s*40,-100,31,-104);
            g.FillPath(mint,leaf);g.DrawPath(edge,leaf);
        }
        g.Restore(saved);
    }
}
