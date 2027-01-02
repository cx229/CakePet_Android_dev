using System.Drawing;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void RestCoat(Contour edge,params int[] tips)
    {
        // The breast faces the ground during a stretch and is hidden by
        // the arms or chin in folded rests. Keep the chin patch on the head.
        if(look.TintedPaws||look.ChestPatch||pose.LongStretch&&tips.Length==1)
        {
            using var mask=new GraphicsPath();
            mask.AddPolygon(edge.Points.ToArray());
            g.FillPath(fur,mask);
            if(look.TintedPaws)foreach(int j in tips)MintTip(mask,B(j,7,8));
        }
        else Coat(edge.Points,2);
        Trace(edge.Points,line,0,edge.Points.Count-1);
    }

    // A side sleeper rests on one flank. The knee rounds forward into a
    // folded foot, while the lower forearm supports the flattened cheek.
    private void SideSkin()
    {
        var back=B(2,-8,-131);
        var c=new Contour(back);
        c.To(B(2,104,-135),B(3,66,-103),B(3,103,-24));
        c.To(B(3,128,7),B(15,55,-33),B(16,17,-29));
        c.To(B(16,57,-17),B(16,41,31),B(16,7,32));
        c.To(B(16,-54,36),B(22,42,27),B(22,-14,28));
        c.To(B(19,-117,41),B(1,-124,141),B(1,-145,39));
        c.To(B(1,-170,-74),B(2,-133,-129),back);
        RestCoat(c,16);
        using var leg=new GraphicsPath();
        leg.AddBezier(B(18,-128,7),B(18,-122,-62),B(18,-29,-77),B(18,-7,-10));
        leg.AddBezier(B(18,-7,-10),B(18,7,27),B(19,52,-29),B(19,38,14));
        leg.AddBezier(B(19,38,14),B(19,34,32),B(19,13,34),B(19,-6,33));
        g.FillPath(fur,leg);
        if(look.TintedPaws)MintTip(leg,B(19,3,14));
        using var crease=Stroke(Detail,8);
        g.DrawPath(crease,leg);
    }

    // An open shoulder merges into the coat. Both edges travel through
    // the bent elbow, with the marked toes always at the wrist end.
    private void SideArm()
    {
        bool cover=pose.RestStyle=="cover";
        PointF S(float x,float y)=>B(11,x,y);
        PointF E(float x,float y)=>B(12,x,y);
        PointF F(float x,float y)=>B(13,x*paw,y*paw);
        using var arm=new GraphicsPath();
        if(cover)
        {
            arm.AddBezier(S(-40,-22),E(-73,-68),F(-69,-19),F(-20,-40));
            arm.AddBezier(F(-20,-40),F(23,-58),F(62,3),F(21,32));
            arm.AddBezier(F(21,32),F(-23,68),E(47,43),E(-14,67));
            arm.AddBezier(E(-14,67),E(-33,74),S(-19,64),S(-32,52));
        }
        else
        {
            arm.AddBezier(S(-17,-37),E(7,-31),F(-76,-51),F(-7,-43));
            arm.AddBezier(F(-7,-43),F(49,-34),F(50,38),F(-6,40));
            arm.AddBezier(F(-6,40),E(24,76),E(-39,46),S(-36,30));
        }
        g.FillPath(fur,arm);
        if(look.TintedPaws)MintTip(arm,F(1,0));
        PointF Cuff(float x,float y)=>F(-y,cover?x+.46f*y:x-.32f*y);
        if(look.GoldGuard)GoldGuard(arm,Cuff,1,46);
        else if(look.WrapPaw)Wrap(arm,(x,y)=>Cuff(x,y+46),1);
        else if(look.Socks)WolfSock(arm,Cuff,1,true);
        using var ink=Stroke(Detail,9);
        g.DrawPath(ink,arm);
    }

    private void StretchSkin()
    {
        // The far forefoot and far hock stay behind the load-bearing side.
        var back=B(1,-7,-160);
        var heel=new Contour(B(20,-27,3));
        heel.To(B(21,34,-32),B(22,15,-64),B(22,39,-19));
        heel.To(B(22,70,32),B(22,15,44),B(22,-36,26));
        heel.To(B(21,-57,11),B(20,-44,74),B(20,-27,3));
        RestCoat(heel,22);
        var other=new Contour(B(14,-38,-24));
        other.To(B(15,28,-18),B(16,13,-50),B(16,41,-20));
        other.To(B(16,75,24),B(16,22,42),B(16,-46,26));
        other.To(B(15,-29,99),B(14,-83,47),B(14,-38,-24));
        RestCoat(other,16);
        var c=new Contour(back);
        c.To(B(1,96,-164),B(2,67,-152),B(3,44,-87));
        c.To(B(3,134,-31),B(12,41,-18),B(13,-2,-43));
        c.To(B(13,50,-39),B(13,62,29),B(13,4,31));
        // Match StrideBody's hanging belly. The shoulder and hock keep
        // the abdomen rounded even when the neck drops below the hips.
        var brisket=B(3,-14,Math.Min(161,965-At(3).Y));
        var fold=B(1,46,143+.23f*(789-At(1).Y));
        c.To(B(13,-90,36),OffsetRoot(brisket,58,8),brisket);
        c.To(OffsetRoot(brisket,-69,-10),OffsetRoot(fold,52,2),fold);
        c.To(OffsetRoot(fold,-41,-1.6f),B(19,52,-27),B(19,58,-9));
        c.To(B(19,80,43),B(19,-48,46),B(19,-53,9));
        c.To(B(18,-66,-11),B(1,-175,-154),back);
        RestCoat(c,13,19);
        using var pawShape=new GraphicsPath();
        pawShape.AddPolygon(c.Points.ToArray());
        PointF Band(float x,float y)=>B(13,y-42,x);
        if(look.GoldGuard)GoldGuard(pawShape,Band,1,0);
        else if(look.WrapPaw)Wrap(pawShape,Band,1);
        else if(look.Socks)WolfSock(pawShape,Band,1,true);
    }
}
