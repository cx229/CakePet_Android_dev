using System.Drawing;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private static readonly Color JadeTip=Color.FromArgb(187,241,236);

    private void JadeEars(GraphicsPath skin)
    {
        var saved=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            using var shade=new LinearGradientBrush(E(-42,-12),E(36,2),
                Color.FromArgb(80,172,167),JadeTip);
            using var ear=new GraphicsPath();
            ear.AddBezier(E(-34,21),E(-31,-8),E(-19,-55),E(-7,-51));
            ear.AddBezier(E(-7,-51),E(7,-46),E(25,-19),E(34,-5));
            ear.AddBezier(E(34,-5),E(10,-4),E(-14,5),E(-34,21));
            g.FillPath(shade,ear);
        }
        g.Restore(saved);
    }

    private void DragonHorns()
    {
        // Two independent roots on the skull. Ear articulation never moves the horns.
        using var edge=Stroke(look.Line,7);
        for(int side=-1;side<=1;side+=2)
        {
            PointF H(float x,float y)=>Crown(side*(56+x)+pose.Yaw*16,y-109+pose.HeadPitch*7);
            using var horn=new GraphicsPath();
            horn.AddBezier(H(-4,3),H(-12,-3),H(-26,-24),H(-18,-32));
            horn.AddBezier(H(-18,-32),H(-14,-36),H(-8,-28),H(-4,-25));
            horn.AddBezier(H(-4,-25),H(-1,-41),H(8,-60),H(15,-57));
            horn.AddBezier(H(15,-57),H(26,-51),H(22,-12),H(6,3));
            horn.AddBezier(H(6,3),H(3,6),H(-1,6),H(-4,3));
            using var tint=new LinearGradientBrush(H(0,8),H(0,-62),
                Color.FromArgb(88,135,151),Color.White);
            tint.InterpolationColors=new ColorBlend
            {
                Positions=[0,.48f,.86f,1],
                Colors=[Color.FromArgb(88,135,151),Color.FromArgb(158,214,219),Color.White,Color.White]
            };
            g.FillPath(tint,horn);
            g.DrawPath(edge,horn);
        }
    }

    private void JadeScales(GraphicsPath skin)
    {
        // In a frontal seat the flank turns behind the lap and tail.
        float visible=1-Math.Clamp(pose.TailFront+pose.Peek,0,1);
        if(visible<.01f||pose.Has("outing"))return;
        var saved=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        // The rump follows the pelvis, including turns and rolling. The tail and
        // foreground legs are drawn later, so they can hide the scales naturally.
        float sit=Math.Clamp(pose.TailFront,0,1);
        float x=-35-120*sit+132*pose.Hang;
        float y=-23+92*sit+23*pose.Hang-20*pose.Flat;
        PointF S(float dx,float dy)=>B(1,x+dx,y+dy);
        using var fill=new LinearGradientBrush(S(0,-38),S(0,35),Fade(JadeTip,visible),Fade(Color.FromArgb(80,177,169),visible));
        void Scale(float dx,float dy)
        {
            PointF Q(float a,float b)=>S(dx+a,dy+b);
            using var scale=new GraphicsPath();
            scale.AddBezier(Q(0,-15),Q(4,-12),Q(12,-6),Q(14,-4));
            scale.AddBezier(Q(14,-4),Q(13,5),Q(8,11),Q(0,13));
            scale.AddBezier(Q(0,13),Q(-8,11),Q(-13,5),Q(-14,-4));
            scale.AddLine(Q(-14,-4),Q(0,-15));
            g.FillPath(fill,scale);
        }
        Scale(0,-16);Scale(-17,12);Scale(17,12);
        g.Restore(saved);
    }
}
