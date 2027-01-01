using System.Drawing;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // The neck is the origin. Both feed modes share the jaw mount, including
    // its vertical displacement when the cat looks up from the ledge.
    private void DrinkPotion(PointF jaw,float phase,int swallow=0)
    {
        float approach=Math.Clamp(phase/.75f,0,1);
        float lift=Math.Clamp((phase-.55f)/.45f,0,1);
        var lip=Offset(jaw,Math.Min(264,839-jaw.X)*(1-approach),(-371-177*pose.Peek)*(1-approach));
        float angle=-12-77*lift;
        float fill=1-.25f*lift;
        if(swallow>0)
        {
            angle=-94-6*swallow;
            fill=swallow switch {1=>.52f,2=>.29f,_=>0};
        }
        Potion(lip,angle,.86f,fill);
    }

    private void Potion(PointF lip,float degrees,float scale,float fill)
    {
        var state=g.Save();
        g.TranslateTransform(lip.X,lip.Y);
        g.RotateTransform(degrees);
        g.ScaleTransform(scale,scale);
        using var outline=Stroke(Color.FromArgb(28,66,81),10);
        using var glass=new SolidBrush(Color.FromArgb(225,242,253,255));
        using var shine=Stroke(Color.White,8);
        using var flask=new GraphicsPath();
        flask.AddLine(-25,4,-25,72);
        flask.AddLine(-25,72,-102,197);
        flask.AddBezier(-102,197,-110,210,-101,218,-88,218);
        flask.AddLine(-88,218,88,218);
        flask.AddBezier(88,218,101,218,110,210,102,197);
        flask.AddLine(102,197,25,72);
        flask.AddLine(25,72,25,4);
        flask.CloseFigure();
        g.FillPath(glass,flask);
        if(fill>.01f)
        {
            // Counter-rotate the liquid inside a fixed glass silhouette.
            var clip=g.Save();
            g.SetClip(flask,CombineMode.Intersect);
            g.RotateTransform(-degrees);
            float radians=degrees*MathF.PI/180;
            float c=MathF.Cos(radians),s=MathF.Abs(MathF.Sin(radians));
            float bottom=Math.Max(25*s,213*c+94*s);
            float level=bottom-fill*(105*Math.Max(0,c)+132*s);
            using var fluid=new LinearGradientBrush(new PointF(0,level-6),new PointF(0,bottom+12),
                Color.FromArgb(76,234,232),Color.FromArgb(13,129,223));
            g.FillRectangle(fluid,-260,level,520,300);
            using var surface=Stroke(Color.FromArgb(153,255,241),7);
            g.DrawLine(surface,-260,level,260,level);
            g.Restore(clip);
        }
        g.DrawPath(outline,flask);
        g.DrawLine(shine,-12,26,-12,64);
        g.DrawLine(shine,-45,133,-72,179);
        if(fill>.4f)
        {
            using var spark=new SolidBrush(PaleGold);
            g.FillPolygon(spark,new PointF[]{new(43,147),new(49,165),new(64,171),new(49,176),
                new(43,194),new(37,176),new(22,171),new(37,165)});
            g.FillEllipse(Brushes.White,7,181,10,10);
        }
        g.FillRectangle(new SolidBrush(Color.Azure),-34,-4,68,17);
        g.DrawPolygon(outline,[new(-34,-4),new(34,-4),new(34,13),new(-34,13)]);
        g.Restore(state);
    }
}
