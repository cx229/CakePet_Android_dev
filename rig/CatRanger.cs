using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void RangerFace(GraphicsPath skin)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var frost=new SolidBrush(look.Mark);
        // Follow the bridge of the nose through head turns. The two sloping
        // edges keep their pitch as the mouth opens and closes.
        var bridge=(bones[8].Translation+bones[9].Translation)*.5f;
        PointF M(float x,float y)=>P(bridge+Vector2.TransformNormal(new Vector2(x,y),bones[5]));
        g.FillPolygon(frost,new[]{M(-345,167),M(-6,-31),M(6,-31),M(345,167),M(345,300),M(-345,300)});
        using var lining=new SolidBrush(Color.FromArgb(202,80,96));
        using var shade=new SolidBrush(Color.FromArgb(158,156,175));
        for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            g.FillPolygon(frost,new[]{E(-53,-92),E(17,-100),E(34,-17),E(-51,-15)});
            using var ear=new GraphicsPath();
            ear.AddBezier(E(-36,19),E(-32,-13),E(-21,-62),E(-9,-50));
            ear.AddBezier(E(-9,-50),E(1,-43),E(21,-22),E(28,-2));
            ear.AddLine(E(28,-2),E(8,-8));
            ear.AddLine(E(8,-8),E(11,2));
            ear.AddLine(E(11,2),E(-5,-5));
            ear.AddLine(E(-5,-5),E(-6,5));
            ear.CloseFigure();
            g.FillPath(j==7?lining:shade,ear);
        }
        // Paint the brow marks in head space, independent of blink and eye size.
        // The eyes rise 42 units when tracking a meal. Let the brow follow
        // only partway so it clears the tilted brim.
        float browY=-83+24*Math.Clamp(pose.Gaze,0,1);
        for(int s=-1;s<=1;s+=2)
        {
            PointF B(float x,float y)=>M(s*(60+x),browY+y-.36f*x);
            using var brow=new GraphicsPath();
            brow.AddBezier(B(-14,0),B(-14,-16),B(14,-16),B(14,0));
            brow.AddBezier(B(14,0),B(14,16),B(-14,16),B(-14,0));
            g.FillPath(frost,brow);
        }
        g.Restore(state);
    }

    private void RangerEye(int joint,float open,string style)
    {
        using var eyeShine=new SolidBrush(look.Glint);
        var state=g.Save();
        int sign=joint==8?-1:1;
        g.ScaleTransform(sign,open);
        var setting=pose.Eyes?.ForJoint(joint);
        var offset=OffsetEye(joint,style);
        float x=sign*(offset.X+14*pose.Gaze)-5*pose.Hang;
        float y=offset.Y-9*pose.Gaze;
        float size=setting?.Pupil??1,shine=setting?.Shine??1;
        using var rim=new GraphicsPath();
        rim.AddBezier(-53,-30,-38,-43,16,-39,54,-21);
        rim.AddBezier(54,-21,51,21,37,55,0,55);
        rim.AddBezier(0,55,-38,55,-56,21,-53,-30);
        g.FillPath(Brushes.White,rim);
        var clip=g.Save();
        g.SetClip(rim,CombineMode.Intersect);
        using var disc=new GraphicsPath();
        disc.AddEllipse(Box(new(x,y),44*size,58*size));
        using var iris=new LinearGradientBrush(new PointF(0,y-39),new PointF(0,y+59),
            look.Gradient?look.IrisTop:look.Iris,look.Iris);
        g.FillPath(iris,disc);
        g.SetClip(disc,CombineMode.Intersect);
        using var rose=new SolidBrush(look.Pupil);
        g.FillEllipse(rose,Box(new(x+3,y-18),17*size,21*size));
        if(shine>0)g.FillEllipse(eyeShine,Box(new(x+1,y+57),34*shine,22*shine));
        g.Restore(clip);
        using var border=Stroke(look.EyeLine,5.5f);
        g.DrawPath(border,rim);
        using var ink=new SolidBrush(look.EyeLine);
        using var lid=new GraphicsPath();
        lid.AddBezier(-56,-25,-49,-58,15,-37,65,-30);
        lid.AddLine(65,-30,53,-2);
        lid.AddBezier(53,-2,48,-20,-28,-40,-56,-25);
        g.FillPath(ink,lid);
        g.DrawLine(border,54,17,60,19);
        g.Restore(state);
    }

    private void RangerHat()
    {
        // A single skull attachment. Keep both ears visible and tuck the brim
        // inwards when the pet rolls up beside its tail.
        float tuck=pose.Dizzy;
        PointF H(float x,float y)=>At(5,x*(1-.26f*tuck)-7,-122+10*tuck+(y-.095f*x)*(1-.36f*tuck));
        using var edge=Stroke(Color.FromArgb(39,33,52),8);
        using var band=new SolidBrush(Color.FromArgb(46,40,59));
        using var silver=new SolidBrush(Color.FromArgb(211,210,225));
        using var pearl=new SolidBrush(Color.FromArgb(255,254,250));
        using var crown=new GraphicsPath();
        crown.AddBezier(H(-62,0),H(-61,-17),H(-58,-58),H(-51,-66));
        crown.AddBezier(H(-51,-66),H(-33,-79),H(44,-71),H(58,-58));
        crown.AddLine(H(58,-58),H(64,2));
        crown.CloseFigure();
        g.FillPath(pearl,crown);
        var clip=g.Save();
        g.SetClip(crown,CombineMode.Intersect);
        g.FillPolygon(silver,new[]{H(37,-76),H(69,-63),H(67,0),H(29,0)});
        g.FillPolygon(band,new[]{H(-67,-34),H(68,-28),H(68,5),H(-67,5)});
        for(int i=-1;i<=1;i++)
        {
            float x=41*i;
            g.FillPolygon(pearl,new[]{H(x-20,0),H(x,-25+2*i),H(x+19,1)});
        }
        g.Restore(clip);
        g.DrawPath(edge,crown);
        using var brim=new GraphicsPath();
        brim.AddBezier(H(-115,-17),H(-77,-10),H(-31,-8),H(7,1));
        brim.AddBezier(H(7,1),H(38,5),H(96,-25),H(116,-24));
        brim.AddBezier(H(116,-24),H(91,12),H(37,29),H(-11,26));
        brim.AddBezier(H(-11,26),H(-66,23),H(-106,3),H(-115,-17));
        g.FillPath(pearl,brim);
        g.DrawPath(edge,brim);
        using var red=new SolidBrush(Color.FromArgb(182,44,72));
        using var trim=Stroke(Color.FromArgb(62,34,54),5);
        using var feather=new GraphicsPath();
        feather.AddBezier(H(58,-10),H(60,-47),H(84,-46),H(94,-58));
        feather.AddBezier(H(94,-58),H(92,-32),H(85,-24),H(58,-10));
        g.FillPath(red,feather);
        g.DrawPath(trim,feather);
        g.FillPolygon(silver,new[]{H(45,-17),H(52,-29),H(66,-19),H(56,-8)});
    }

    private void CrescentCollar(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(show<=.02f)return;
        float profile=pose.Has("outing")?0:Math.Clamp(pose.Side,0,1);
        int mid=80+(int)MathF.Round(9*profile);
        var axis=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-axis.Y,axis.X);
        var center=V(rim[mid]);
        float drop=Math.Min(1-.33f*pose.Hang-.35f*profile,Math.Clamp((980-center.Y)/62,0,1));
        if(drop<.12f)return;
        var state=ProtectPaws();
        PointF Q(float x,float y)=>P(center+axis*x*(1-.19f*pose.Hang-.21f*profile)+down*(y*drop-.001f*x*x));
        using var cloth=new SolidBrush(Fade(Color.FromArgb(61,55,78),show));
        using var edge=Stroke(Fade(Color.FromArgb(37,32,49),show),6);
        using var pale=new SolidBrush(Fade(Color.FromArgb(234,232,241),show));
        using var red=new SolidBrush(Fade(Color.FromArgb(204,52,68),show));
        var strip=new[]{Q(-98,-1),Q(98,-1),Q(71,24),Q(38,23),Q(0,43),Q(-38,23),Q(-71,24)};
        g.FillPolygon(cloth,strip);g.DrawPolygon(edge,strip);
        foreach(int s in new[]{-1,1})
            g.FillPolygon(pale,new[]{Q(40*s,3),Q(75*s,3),Q(59*s,22)});
        using var clasp=new GraphicsPath();
        clasp.AddBezier(Q(0,2),Q(35,2),Q(35,57),Q(0,57));
        clasp.AddBezier(Q(0,57),Q(-35,57),Q(-35,2),Q(0,2));
        g.FillPath(pale,clasp);g.DrawPath(edge,clasp);
        using var crescent=new GraphicsPath();
        crescent.AddBezier(Q(-10,11),Q(24,4),Q(29,51),Q(-11,48));
        crescent.AddBezier(Q(-11,48),Q(6,40),Q(6,19),Q(-10,11));
        g.FillPath(red,crescent);
        g.Restore(state);
    }
}
