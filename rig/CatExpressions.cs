using System.Drawing;

using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private bool Missed=>pose.Mode is "吸引落空" or "吸引落空-探头";
    private bool Low=>pose.Mode is "摸头低落" or "摸头低落-探头";

    private void ReactionMark(PointF ear,float t)
    {
        using var dark=Stroke(Black,16);
        using var light=Stroke(Color.White,8);
        var start=Offset(ear,-111,-66+10*MathF.Sin(MathF.Tau*t));
        if(Missed)
        {
            foreach(var pen in new[]{dark,light})
            {
                g.DrawBezier(pen,Offset(start,-21,-18),Offset(start,-16,-64),Offset(start,58,-33),Offset(start,13,-3));
                g.DrawLine(pen,Offset(start,13,-3),Offset(start,9,11));
                g.DrawLine(pen,Offset(start,9,33),Offset(start,9,34));
            }
        }
        else
        {
            using var blue=Stroke(Color.FromArgb(111,157,203),10);
            for(int i=0;i<3;i++)
            {
                var a=Offset(start,i*21,7*i);
                g.DrawLine(blue,a,Offset(a,-6,41-7*i));
            }
        }
    }

    // Follow accumulated arc length so tuft spacing does not depend on the
    // number of Bezier samples. Trace tight bends instead of bridging ear tips.
    private void Tufts(List<PointF> points,int first,int last,float amount)
    {
        int i=first;
        while(i<last)
        {
            int k=i;
            float distance=0;
            float span=54+14*MathF.Sin(1.8f*i);
            while(k<last&&distance<span)
            {
                distance+=Vector2.Distance(V(points[k]),V(points[k+1]));
                k++;
            }
            var a=V(points[i]);var b=V(points[k]);var d=b-a;
            if(d.Length()<28||d.Length()<.88f*distance)Trace(points,line,i,k);
            else
            {
                var n=Vector2.Normalize(new Vector2(d.Y,-d.X));
                var tip=a+d*(.62f+.16f*MathF.Cos(i))+n*((24+9*MathF.Sin(i*3.7f))*amount);
                using var tuft=new GraphicsPath();
                tuft.AddBezier(P(a),P(a+d*.3f),P(tip-d*.15f),P(tip));
                tuft.AddBezier(P(tip),P(tip+d*.05f-n*9),P(b-d*.28f),P(b));
                g.FillPath(fur,tuft);
                g.DrawPath(line,tuft);
            }
            i=k;
        }
    }
}