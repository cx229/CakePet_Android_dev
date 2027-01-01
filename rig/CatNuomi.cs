using System.Drawing;

using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void NuomiEars(List<PointF> rim)
    {
        var state=g.Save();
        using var face=new GraphicsPath();
        face.AddPolygon(rim.ToArray());
        g.SetClip(face,CombineMode.Intersect);
        using var blue=new SolidBrush(look.DarkEars?Color.FromArgb(37,37,41):Color.FromArgb(189,228,232));
        for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            using var ear=new GraphicsPath();
            if(look.DarkEars)
            {
                ear.AddBezier(E(-35,25),E(-32,-17),E(-16,-58),E(-6,-49));
                ear.AddBezier(E(-6,-49),E(9,-40),E(16,-9),E(23,-3));
                g.FillPath(blue,ear);
                continue;
            }
            ear.AddBezier(E(-22,19),E(-23,-5),E(-13,-46),E(-4,-40));
            ear.AddBezier(E(-4,-40),E(6,-36),E(17,-16),E(20,1));
            ear.CloseFigure();
            g.FillPath(blue,ear);
        }
        g.Restore(state);
    }

    // Paint behind the lower outer lid in eye space. The inner edge shares
    // its curve with the lid, so even a closed eye has no gap above the mark.
    private void EyeAccent(int joint,PointF start,PointF a,PointF b,PointF end,float width,float depth)
    {
        // Only reflect the outer-lid marking. Pupil movement and highlights stay aligned.
        if(joint==8)
        {
            start.X=-start.X;a.X=-a.X;b.X=-b.X;end.X=-end.X;width=-width;
        }
        using var mark=new GraphicsPath();
        mark.AddBezier(start,a,b,end);
        mark.AddBezier(end,Offset(b,width*.25f,depth),Offset(a,width,depth*.65f),start);
        using var red=new SolidBrush(look.EyeAccentColor);
        g.FillPath(red,mark);
    }

    private void Bow(List<PointF> rim)
    {
        float visible=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(visible<=0)return;
        // Small knot on the final jaw curve. Follow its tangent as the head turns.
        int mid=80+(int)MathF.Round(3*pose.Side);
        var axis=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-axis.Y,axis.X);
        var center=V(rim[mid])+down*9;
        PointF Q(float x,float y)=>P(center+axis*x+down*y);
        using var silver=new SolidBrush(Fade(Color.FromArgb(200,198,211),visible));
        using var border=Stroke(Fade(look.Line,visible),6);
        for(int s=-1;s<=1;s+=2)
        {
            PointF B(float x,float y)=>Q(s*x,y);
            var ribbon=new[]{B(1,5),B(10,5),B(20,29),B(8,33)};
            g.FillPolygon(silver,ribbon);
            g.DrawPolygon(border,ribbon);
            using var loop=new GraphicsPath();
            loop.AddBezier(B(4,-5),B(31,-17),B(41,-14),B(36,1));
            loop.AddBezier(B(36,1),B(32,18),B(27,15),B(4,5));
            loop.CloseFigure();
            g.FillPath(silver,loop);
            g.DrawPath(border,loop);
        }
        var knot=new[]{Q(-8,-7),Q(8,-7),Q(7,7),Q(-7,7)};
        g.FillPolygon(silver,knot);
        g.DrawPolygon(border,knot);
    }

    private void Constellation(List<PointF> a,List<PointF> b,int begin,PointF[] shell)
    {
        // Indices refer to the whole 60-step tail, including hidden sections.
        ReadOnlySpan<int> stars=[21,33,45,57];
        ReadOnlySpan<float> across=[.54f,.33f,.66f,.47f];
        var state=g.Save();
        using var clip=new GraphicsPath();
        clip.AddPolygon(shell);
        g.SetClip(clip,CombineMode.Intersect);
        using var gold=new SolidBrush(Color.FromArgb(242,208,133));
        using var link=Stroke(Color.FromArgb(225,196,138),5);
        PointF On(int i,float t)=>Mix(a[i-begin],b[i-begin],t);
        for(int n=1;n<stars.Length;n++)
        {
            int start=stars[n-1],end=stars[n];
            float acrossStart=across[n-1],acrossEnd=across[n];
            PointF Sample(int i)=>On(i,acrossStart+(acrossEnd-acrossStart)*(i-start)/(end-start));
            for(int k=Math.Max(begin,start);k<end;k++)
                g.DrawLine(link,Sample(k),Sample(k+1));
        }
        for(int n=0;n<stars.Length;n++)
            if(stars[n]>=begin)g.FillEllipse(gold,Box(On(stars[n],across[n]),11,11));
        g.Restore(state);
    }
}
