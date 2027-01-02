using System.Drawing;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // A sleeping profile presents the left edge of the brow to the thigh.
    // The far eye is around the nose. In deep sleep both eyes are tucked in.
    private void CurledHead()
    {
        bool buried=pose.RestStyle=="deepCoil";
        PointF H(float x,float y)=>At(5,x,y);
        PointF Far(float x,float y)=>At(6,x,look.WolfEars&&y<0?y*1.4f:y);
        PointF Near(float x,float y)=>At(7,x,look.WolfEars&&y<0?y*1.4f:y);
        using var fine=Stroke(Detail,8);
        var c=new Contour(H(-165,72));
        if(buried)
        {
            // In this view the rounded crown faces the viewer. The two
            // backs of the ears share a diagonal axis across the crown.
            c.To(H(-198,20),H(-167,-24),Far(-56,11));
            c.To(Far(-42,-78),Far(-5,-97),Far(59,-2));
            c.To(H(40,-155),H(103,-107),Near(-51,2));
            c.To(Near(-6,-88),Near(38,-84),Near(58,20));
            c.To(H(83,132),H(47,158),H(-38,147));
            c.To(H(-98,139),H(-147,103),H(-165,72));
            Coat(c.Points,5);
            Trace(c.Points,line,0,42);
            Trace(c.Points,fine,42,48);
            Trace(c.Points,line,56,120);
            // The muzzle slips behind the nearer thigh. Both the skin and
            // the outline follow the knee, not the independently moving head.
            var knee=B(18,-56,-78-4*pose.Breath);
            var thigh=new Contour(B(18,-157,21));
            thigh.To(B(18,-154,-30),B(18,-108,-76),knee);
            thigh.To(B(18,33,-81),B(18,85,-6),B(18,68,66));
            thigh.To(B(18,61,95),B(19,26,-16),B(19,11,16));
            g.FillPolygon(fur,thigh.Points.ToArray());
            Trace(thigh.Points,fine,0,60);
        }
        else
        {
            c.To(H(-193,47),H(-152,-18),Far(-37,17));
            c.To(Far(-38,-74),Far(15,-85),Far(58,-1));
            c.To(H(-39,-120),H(-34,-118),Near(-57,-1));
            c.To(Near(-7,-86),Near(38,-92),Near(59,17));
            c.To(H(144,-57),H(176,-32),H(171,39));
            c.To(H(166,152),H(97,176),H(2,177));
            c.To(H(-87,178),H(-145,118),H(-165,72));
            Coat(c.Points,5);
            Trace(c.Points,line,0,15);Dot(c.Points[17],4);
            Trace(c.Points,line,19,84);
            Trace(c.Points,line,91,140);
            Eye(9);
        }
        if(look.WolfLock)BlueEarLock();
        if(look.EarTag)EarTag(Near(44,8),bones[7]);
        if(look.CrownHorns)CrownHorns();
        else if(look.DragonHorns)DragonHorns();
        if(look.SilkHat)SilkHat();
        else if(look.RangerHat)RangerHat();
        if(look.CloudEarring)CloudEarring();
        if(look.FireflyClip)FireflyClip();
    }

    private void FoldedSkin()
    {
        using var crease=Stroke(Detail,8);
        if(pose.RestStyle=="loaf")
        {
            // Both paws turn back under the brisket. Draw only the fold at
            // each wrist, with one unbroken silhouette across the underside.
            var back=B(2,-42,-147);
            var c=new Contour(back);
            c.To(B(2,104,-152),B(3,146,-108),B(15,47,-66));
            c.To(B(15,63,-5),B(15,36,46),B(16,27,33));
            c.To(B(16,-49,42),B(19,11,42),B(19,-56,31));
            c.To(B(18,-36,53),B(1,-167,111),B(1,-151,1));
            c.To(B(1,-137,-85),B(2,-154,-143),back);
            RestCoat(c);
        }
        else if(pose.CurledUp)
        {
            var back=B(2,0,-123);
            var c=new Contour(back);
            // Continue the back into the weight-bearing cheek. Sink the
            // remaining body edge under the skull instead of outlining it twice.
            bool deep=pose.RestStyle=="deepCoil";
            if(deep)c.To(B(2,160,-123),B(3,100,-62),At(5,121,-33));
            else c.To(B(2,175,-125),B(3,125,-48),At(5,167,-3));
            c.To(B(15,36,-55),B(16,22,-26),B(16,-54,-25));
            c.To(B(19,-19,55),B(18,-203,181),B(1,-149,-32));
            c.To(B(1,-136,-134),B(2,-139,-119),back);
            RestCoat(c);
            if(deep)return;
            // The raised knee separates flank and chest, then rounds into
            // the hollow under the cheek. The paws fold below that curve.
            var knee=B(18,-30,-76-3*pose.Breath);
            g.DrawBezier(crease,B(18,-121,25),B(18,-121,-32),B(18,-83,-76),knee);
            g.DrawBezier(crease,knee,B(18,55,-76),B(18,68,34),B(19,-21,-6));
        }
        else
        {
            // The outer edges of both arms continue through the shoulder
            // into the back. Only the inside edges emerge below the cheeks.
            var back=B(2,0,-106);
            var c=new Contour(back);
            c.To(B(2,163,-124),B(21,40,-117),B(21,54,23));
            c.To(B(15,74,-23),B(16,37,-40),B(16,47,-7));
            c.To(B(16,60,41),B(16,-7,39),B(16,-68,26));
            c.To(B(16,-160,34),B(13,168,35),B(13,68,26));
            c.To(B(13,7,39),B(13,-61,41),B(13,-47,-7));
            c.To(B(13,-37,-40),B(12,-73,-23),B(18,-6,23));
            c.To(B(18,4,-106),B(2,-129,-122),back);
            RestCoat(c,13,16);
            g.DrawBezier(crease,B(18,-6,23),B(18,15,10),B(12,-7,-53),B(12,24,-58));
            g.DrawBezier(crease,B(21,54,23),B(21,40,10),B(15,8,-53),B(15,-24,-58));
        }
    }
}
