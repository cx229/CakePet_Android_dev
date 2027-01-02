using System.Drawing;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private float CartonFlight=>Math.Clamp((pose.ComicTime-700)/600f,0,1);

    // Keep the entire cat (including every skin layer) in one coordinate system.
    // The camera follows the jump and settles on the open box.
    private (float X,float Y,float Size) CartonPlacement()
    {
        const float size=.74f;
        float t=pose.ComicTime,u=CartonFlight;
        float move=Math.Clamp((t-600)/670,0,1);
        float center=212+288*move*(2-move);
        if(t>=700&&t<1300)center+=38*(1-u);
        float ground=t<700?990-36*move:t<1300?1030+92*u-290*4*u*(1-u):955;
        return (center-500*size,ground-990*size,size);
    }

    private void DrawCarton(bool front)
    {
        float u=CartonFlight;
        float x=686-186*u*u*(3-2*u);
        using var edge=Stroke(Color.FromArgb(95,66,50),8);
        void Panel(int r,int green,int b,params PointF[] points)
        {
            using var paper=new SolidBrush(Color.FromArgb(r,green,b));
            g.FillPolygon(paper,points);
            g.DrawPolygon(edge,points);
        }
        if(!front)
        {
            Panel(176,117,71,new(x-216,714),new(x+216,714),new(x+258,868),new(x-258,868));
            Panel(233,180,118,new(x-216,714),new(x-258,868),new(x-300,820),new(x-254,696));
            Panel(233,180,118,new(x+216,714),new(x+258,868),new(x+300,820),new(x+254,696));
            return;
        }
        Panel(227,166,99,new(x-258,862),new(x+258,862),new(x+246,989),new(x-246,989));
        using var tape=new SolidBrush(Color.FromArgb(249,213,156));
        g.FillRectangle(tape,x-42,866,84,119);
        using var crease=Stroke(Color.FromArgb(252,222,170),6);
        g.DrawLine(crease,x-248,872,x+248,872);
        using var stamp=new SolidBrush(Color.FromArgb(132,83,49));
        g.FillEllipse(stamp,x-20,929,40,26);
        for(int i=-1;i<=1;i++)g.FillEllipse(stamp,x+18*i-7,904+8*i*i,14,17);
    }
}
