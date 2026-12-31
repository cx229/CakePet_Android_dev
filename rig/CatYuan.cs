using System.Drawing;

using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void YuanFace(List<PointF> rim)
    {
        var state=g.Save();
        using var clip=new GraphicsPath();
        clip.AddPolygon(rim.ToArray());
        g.SetClip(clip,CombineMode.Intersect);
        using var blush=new SolidBrush(look.Mark);
        using var lid=Stroke(look.Pupil,22);
        using var spot=new SolidBrush(look.Pupil);
        for(int eye=8;eye<=9;eye++)
        {
            int sign=eye==8?-1:1;
            PointF L(float x,float y)=>At(eye,sign*x,y);
            g.FillEllipse(blush,Box(L(35,42),37,35));
            if(pose.Has("joy"))
                g.DrawBezier(lid,L(-41,9),L(-19,-16),L(19,-16),L(41,9));
            else if(pose.Has("wait")&&Low)
                g.DrawBezier(lid,L(-40,-5),L(-19,11),L(17,17),L(40,4));
            else if(pose.Has("wait")&&Missed)
                g.DrawLine(lid,L(-38,-8),L(39,6));
            else g.DrawBezier(lid,L(-41,7),L(-16,2),L(19,-4),L(41,-7));
            if(eye==9)g.FillEllipse(spot,Box(L(60,21),5.4f,5.4f));
        }
        g.Restore(state);
        var collarState=ProtectPaws();
        YuanBell(rim);
        g.Restore(collarState);
    }

    private void YuanBell(List<PointF> rim)
    {
        float exposed=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(exposed<=0)return;
        // Sample the finished chin, including its profile correction. Shorten
        // the far side of the cord as the chest turns away from the viewer.
        float turn=pose.Side;
        PointF Jaw(float index)
        {
            int k=(int)index;
            return Mix(rim[k],rim[k+1],index-k);
        }
        float middle=82+1.3f*turn;
        PointF pivot=Jaw(middle);
        var left=Jaw(middle+8-3*turn);
        var right=Jaw(middle-8+turn);
        PointF Cord(PointF p,float drop)=>OffsetRoot(p,0,drop);
        var a=Cord(left,3);
        var b=Cord(right,3);
        var knot=Cord(pivot,5);
        using var cord=Stroke(Fade(Color.FromArgb(220,48,35),exposed),11);
        g.DrawBezier(cord,a,Mix(a,knot,.45f),Cord(Mix(left,pivot,.74f),6),knot);
        g.DrawBezier(cord,knot,Cord(Mix(right,pivot,.74f),6),Mix(b,knot,.45f),b);

        float swing=Math.Clamp(pose.CollarSwing,-26f,26f)*MathF.PI/180;
        // The pendant rests on the chest. Limit lateral slip while carried.
        float impact=pose.Mode=="落地"?Math.Clamp((1-pose.Squash)*4,0,1):0;
        float trail=pose.Reach*(1-pose.Flat);
        var center=OffsetRoot(knot,-6*MathF.Sin(swing)-9*trail+8*impact,12+2*pose.Hang-4*impact);
        var axis=Vector2.Normalize(V(center)-V(knot));
        Bell(center,axis,exposed);
    }

    private void Bell(PointF center,Vector2 axis,float exposed)
    {
        using var gold=new SolidBrush(Fade(Color.FromArgb(255,193,48),exposed));
        using var yellow=new SolidBrush(Fade(Color.FromArgb(255,234,49),exposed));
        using var slot=Stroke(gold.Color,4);
        g.FillEllipse(gold,Box(center,19,19));
        g.FillEllipse(yellow,Box(center,14.5f,14.5f));
        g.FillEllipse(gold,Box(center,5,5));
        g.DrawLine(slot,center,P(V(center)+axis*15));
    }
}
