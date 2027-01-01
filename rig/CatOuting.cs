using System.Drawing;

using System.Text.Json;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // One pose, viewed through two openings. Draw the complete tail exactly
    // once so its markings stay continuous behind the opaque cardboard.
    private void Outing(JsonElement form)
    {
        using var ink=Stroke(Color.FromArgb(46,30,31),10);
        using var board=new SolidBrush(Color.FromArgb(218,174,129));
        using var flap=new SolidBrush(Color.FromArgb(180,128,86));
        using var shade=new SolidBrush(Color.FromArgb(108,71,50));
        using var tape=new SolidBrush(Color.FromArgb(246,213,164));
        void PaperPiece(Brush paper,params PointF[] points)
        {
            g.FillPolygon(paper,points);
            g.DrawPolygon(ink,points);
        }
        PaperPiece(flap,new(104,205),new(177,77),new(792,77),new(895,205));
        PaperPiece(shade,new(121,199),new(211,120),new(776,120),new(875,199));
        g.FillRectangle(shade,108,198,781,399);
        Tail(false);
        // A single even-odd path keeps the torn opening anti-aliased at icon size.
        PointF[] tear=[new(306,466),new(339,365),new(391,370),new(372,311),
            new(445,325),new(461,254),new(521,297),new(592,231),new(598,286),
            new(677,236),new(665,296),new(757,275),new(728,334),new(804,351),
            new(755,406),new(814,458),new(757,474),new(775,548),new(705,527),
            new(678,588),new(625,551),new(575,593),new(488,569),new(344,585)];
        using var face=new GraphicsPath(FillMode.Alternate);
        face.AddRectangle(new RectangleF(100,191,800,416));
        face.AddPolygon(tear);
        g.FillPath(board,face);
        g.DrawPath(ink,face);
        PaperPiece(tape,new(268,192),new(400,192),new(400,275),new(374,263),
            new(352,276),new(327,265),new(302,277),new(268,267));
        using var fold=Stroke(Color.FromArgb(166,113,76),7);
        g.DrawLine(fold,126,214,237,214);
        g.DrawLine(fold,821,579,872,579);
        g.DrawLine(fold,866,557,872,550);

        // Front legs reach out of the tear. The haunch stays behind the right lip.
        OutingPaw(16);
        var saved=g.Save();
        using var opening=new GraphicsPath();
        opening.AddPolygon(tear[10..20].Concat(new PointF[]{new(646,800),new(0,800),new(0,0),new(658,0)}).ToArray());
        g.SetClip(opening,CombineMode.Intersect);
        float depth=form.ValueKind==JsonValueKind.Object&&form.TryGetProperty("bodyWidth",out var w)&&w.ValueKind==JsonValueKind.Number&&w.TryGetSingle(out var size)
            ?Math.Clamp(size,.8f,1.2f):1;
        var back=new Contour(At(3,-97,-48));
        back.To(At(3,-70,-96),At(2,-45,-149*depth),At(1,7,-136*depth));
        back.To(At(1,119,-141*depth),At(1,180,-18),At(1,184,49));
        back.To(At(1,147,104),At(2,56,145*depth),At(3,-13,162*depth));
        back.To(At(3,-110,192),At(3,-164,45),At(3,-97,-48));
        Coat(back.Points,2);
        g.DrawLines(line,back.Points.ToArray());
        g.Restore(saved);
        g.DrawLines(ink,tear[10..20]);
        OutingPaw(13);

        PaperPiece(tape,new(156,260),new(27,153),new(60,129));
        PaperPiece(tape,new(243,315),new(202,331),new(161,295));
        PaperPiece(tape,new(482,213),new(433,105),new(487,120));
        PaperPiece(tape,new(563,115),new(589,27),new(633,39),new(591,123));
        PaperPiece(tape,new(862,114),new(925,53),new(949,91));
        PaperPiece(tape,new(832,364),new(879,301),new(906,322));
        PaperPiece(tape,new(862,430),new(976,409),new(953,456));
        PaperPiece(tape,new(83,678),new(39,735),new(107,715));
    }

    private void OutingPaw(int joint)
    {
        PointF Q(float x,float y)=>At(joint,x*paw,y*paw);
        using var arm=new GraphicsPath();
        arm.AddBezier(Q(-53,-158),Q(-51,-77),Q(-62,38),Q(-4,44));
        arm.AddBezier(Q(-4,44),Q(50,48),Q(49,-34),Q(48,-149));
        g.FillPath(fur,arm);
        if(look.TintedPaws)MintTip(arm,Q(0,16));
        if(look.Wolf)WolfSock(arm,Q,1);
        if(joint==13&&look.GoldGuard)GoldGuard(arm,Q,1,-39);
        else if(joint==13&&look.WrapPaw)Wrap(arm,(x,y)=>Q(x,y-41),1);
        Pads(joint,arm,paw,1);
        g.DrawPath(line,arm);
    }

    // Hand-lettered 不在家！ in the same rounded ink as the line art. The
    // glyphs keep their metrics on machines without a Chinese font installed.
    private void OutingSign()
    {
        using var plate=new GraphicsPath();
        plate.AddArc(222,816,100,100,180,90);
        plate.AddArc(678,816,100,100,270,90);
        plate.AddArc(678,876,100,100,0,90);
        plate.AddArc(222,876,100,100,90,90);
        plate.CloseFigure();
        g.FillPath(Brushes.White,plate);
        using var pen=Stroke(Color.FromArgb(37,26,32),10);
        g.DrawPath(pen,plate);
        pen.Width=14;
        // 不
        g.DrawLine(pen,286,855,381,855);
        g.DrawBezier(pen,342,857,332,884,309,901,281,914);
        g.DrawLine(pen,334,883,334,945);
        g.DrawLine(pen,354,890,388,920);
        // 在
        g.DrawLine(pen,428,868,522,868);
        g.DrawBezier(pen,468,846,459,876,444,899,420,911);
        g.DrawLine(pen,445,893,445,945);
        g.DrawLine(pen,465,903,523,903);
        g.DrawLine(pen,494,884,494,940);
        g.DrawLine(pen,461,941,529,941);
        // 家
        pen.Width=11;
        g.DrawLine(pen,605,844,609,851);
        g.DrawLines(pen,new PointF[]{new(559,877),new(559,864),new(654,864),new(654,877)});
        g.DrawLine(pen,578,881,634,881);
        g.DrawBezier(pen,604,883,593,892,579,898,561,901);
        g.DrawBezier(pen,597,890,616,908,620,959,592,944);
        g.DrawBezier(pen,599,904,590,913,578,917,563,920);
        g.DrawBezier(pen,606,917,594,930,579,935,560,940);
        g.DrawLine(pen,643,894,622,911);
        g.DrawBezier(pen,617,898,624,918,637,931,656,939);
        // ！
        pen.Width=20;
        g.DrawLine(pen,711,856,705,909);
        using var dot=new SolidBrush(pen.Color);
        g.FillEllipse(dot,692,929,23,23);
    }
}
