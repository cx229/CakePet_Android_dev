using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private static readonly Color FeatherInk=Color.FromArgb(87,79,143);
    private static readonly Color Pearl=Color.FromArgb(255,236,165);
    private static readonly Color Honey=Color.FromArgb(170,99,51);

    private void RobinFace(GraphicsPath skin)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var detail=Stroke(FeatherInk,5);
        if(look.InnerEar=="robin")for(int j=6;j<=7;j++)
        {
            PointF E(float x,float y)=>At(j,j==6?x:-x,y);
            using var inner=new GraphicsPath();
            inner.AddBezier(E(-35,15),E(-30,-12),E(-20,-59),E(-7,-50));
            inner.AddBezier(E(-7,-50),E(5,-42),E(21,-18),E(28,-2));
            inner.AddBezier(E(28,-2),E(3,-6),E(-11,2),E(-35,15));
            using var blush=new LinearGradientBrush(E(0,-55),E(0,19),look.EarMain,look.EarSecond);
            g.FillPath(blush,inner);
            g.DrawBezier(detail,E(-7,-48),E(0,-42),E(16,-22),E(26,-5));
            g.DrawLine(detail,E(5,-10),E(10,-4));
            g.DrawLine(detail,E(-6,-6),E(-2,-1));
        }
        if(!look.CheekGems){g.Restore(state);return;}
        // The three stones stay on one cheek even when the lid is closed.
        using var gold=new SolidBrush(Color.FromArgb(247,185,102));
        using var pink=new SolidBrush(Color.FromArgb(255,207,217));
        using var rose=new SolidBrush(Color.FromArgb(226,121,181));
        using var rim=Stroke(Color.FromArgb(158,85,124),3);
        void Stone(Brush fill,float x,float y)
        {
            var box=Box(At(9,x,y),6.5f,6.5f);
            g.FillEllipse(fill,box);g.DrawEllipse(rim,box);
        }
        Stone(gold,83,25);Stone(pink,73,44);Stone(rose,58,60);
        g.Restore(state);
    }

    private void SongEye(int j,float open,string style)
    {
        using var eyeShine=new SolidBrush(look.Glint);
        var state=g.Save();
        g.ScaleTransform(1,open);
        using var rim=new GraphicsPath();
        rim.AddEllipse(-46,-49,92,98);
        Color MixIris(float f){
            var a=look.Gradient?look.IrisTop:look.Pupil;var b=look.Iris;
            return Color.FromArgb((int)(a.R+(b.R-a.R)*f),(int)(a.G+(b.G-a.G)*f),(int)(a.B+(b.B-a.B)*f));
        }
        using var blue=new LinearGradientBrush(new PointF(0,-52),new PointF(0,52),
            look.Gradient?look.IrisTop:look.Pupil,look.Iris)
        {
            // Keep the upper iris blue. Reserve mint for the reflected light below.
            InterpolationColors=new ColorBlend {Positions=[0,.38f,.72f,1],Colors=[MixIris(0),MixIris(.12f),MixIris(.45f),MixIris(1)]}
        };
        g.FillPath(blue,rim);
        var clip=g.Save();
        g.SetClip(rim,CombineMode.Intersect);
        var settings=pose.Eyes?.ForJoint(j);
        var offset=OffsetEye(j,style);
        float x=offset.X+15*pose.Gaze+(j==8?8:-8)*pose.Hang;
        float y=offset.Y-11*pose.Gaze-7*pose.Hang;
        float size=settings?.Pupil??1,shine=settings?.Shine??1;
        using var center=new SolidBrush(look.Pupil);
        using var green=new SolidBrush(look.Iris);
        using var aqua=new SolidBrush(Color.FromArgb(112,212,255));
        using var glint=new SolidBrush(Color.FromArgb(224,255,164));
        g.FillEllipse(center,Box(new(x,y-5),18*size,21*size));
        using var pool=new GraphicsPath();
        pool.AddBezier(-48,36,-35,2,-16,27,0,22);
        pool.AddBezier(0,22,18,20,28,-7,49,24);
        pool.AddLine(49,54,-48,54);pool.CloseFigure();
        g.FillPath(green,pool);
        if(shine>0)
        {
            g.FillEllipse(eyeShine,Box(new(x-13,y-29),17*shine,14*shine));
            g.FillEllipse(aqua,Box(new(x+14,y-28),5*shine,5*shine));
            g.FillEllipse(glint,Box(new(x+5,y+35),4*shine,6*shine));
            g.FillEllipse(glint,Box(new(x+15,y+32),3*shine,5*shine));
        }
        g.Restore(clip);
        using var edge=Stroke(look.EyeLine,5);
        g.DrawPath(edge,rim);
        // Mirror only the upper lid. Light falls from the same side in both eyes.
        if(j==8)g.ScaleTransform(-1,1);
        using var lashes=new GraphicsPath();
        lashes.AddBezier(-47,-3,-46,-36,-22,-57,4,-55);
        lashes.AddBezier(4,-55,31,-54,42,-32,66,-34);
        lashes.AddBezier(66,-34,64,-23,58,-19,45,-21);
        lashes.AddBezier(45,-21,25,-58,-29,-57,-47,-3);
        using var ink=new SolidBrush(look.EyeLine);
        g.FillPath(ink,lashes);
        g.Restore(state);
    }

    private void SongHalo()
    {
        // Keep the open end visible between the ears when held near the top edge.
        float clearance=pose.Has("outing")?0:16*(1-Math.Clamp(pose.Hang+pose.Dizzy,0,1));
        var center=V(Crown(0,-208+19*pose.Hang-clearance));
        var axis=Vector2.TransformNormal(new Vector2(1,-.17f),CrownFrame());
        var normal=new Vector2(-axis.Y,axis.X);
        float spread=1-.17f*pose.Hang;
        var bounds=Vector2.Abs(axis)*(81*spread)+Vector2.Abs(normal)*25+new Vector2(9);
        center=Vector2.Clamp(center,bounds,new Vector2(1000)-bounds);
        PointF Q(float x,float y)=>P(center+axis*x*spread+normal*y);
        using var halo=new GraphicsPath();
        halo.AddBezier(Q(-58,-14),Q(-108,2),Q(-66,24),Q(4,24));
        halo.AddBezier(Q(4,24),Q(112,24),Q(100,-24),Q(22,-24));
        using var edge=Stroke(Honey,15);
        using var light=Stroke(Pearl,8);
        g.DrawPath(edge,halo);g.DrawPath(light,halo);
        using var trim=Stroke(Honey,4);
        for(int i=2;i>=0;i--)
        {
            float x=17+i*6,y=-25+i*9;
            var feather=new[]{Q(x-18+i*4,y),Q(x+7,y-8),Q(x+22,y-1),Q(x+3,y+6)};
            using var fill=new SolidBrush(i switch {0=>Color.White,1=>Color.FromArgb(197,209,253),_=>Color.Pink});
            g.FillPolygon(fill,feather);g.DrawPolygon(trim,feather);
        }
    }

    // Use the thorax rather than the midpoint of the back. Paint the far wing
    // behind the silhouette and bring the near one over the shoulder in profile.
    private void FeatherWings(bool foreground)
    {
        if(pose.Has("outing"))
        {
            // The near shoulder has cleared the torn flap. The far one is still in the box.
            if(foreground)Feather(B(3,69,-38),new(132,-163),.84f,1,1);
            return;
        }

        if(BackVisible)
        {
            // Fold towards the pelvis. Use the dorsal tangent on both passes,
            // even when the head is below the chest or buried in the flank.
            var frame=BackFrame();
            float lift=pose.CurledUp?90:pose.RestStyle=="sprawl"?56:84;
            float reachBack=pose.CurledUp?145:126;
            var mount=Vector2.Transform(new Vector2(foreground?12:35,foreground?-lift:-lift-19),frame);
            var tip=Vector2.TransformNormal(foreground?new Vector2(-reachBack,-33):new Vector2(-95,-104),frame);
            Feather(P(mount),tip,foreground?.74f:.58f,1,foreground?-1:1);
            return;
        }
        float side=Math.Clamp(Math.Max(pose.Side,Math.Max(Air,pose.Flat)),0,1);
        float peek=Math.Clamp(pose.Peek,0,1),roll=Math.Clamp(pose.Dizzy,0,1);
        float turn=Math.Max(side,roll);
        float nearOpacity=foreground?Math.Clamp((turn-.18f)/.57f,0,1):1;
        if(foreground&&nearOpacity<=0)return;
        for(int sign=-1;sign<=1;sign+=2)
        {
            bool near=sign<0;
            if(!near&&(foreground||roll>=1))continue;
            if(near&&!foreground&&turn>=.75f)continue;

            // B uses the root rotation, including the full roll, but not the
            // independent rotation of the head or the swing of either foreleg.
            var shoulder=B(3,sign*112,6+34*pose.Hang);
            var reach=new Vector2(sign*203,-135);
            float width=1;
            if(peek>0)
            {
                shoulder=Mix(shoulder,B(3,near?-101:154,-6),peek);
                reach=Vector2.Lerp(reach,new(sign*163,-146),peek);
                width-=.19f*peek;
            }
            if(side>0)
            {
                // A shorter, more upright far wing clears the back on low strides.
                float lift=Math.Clamp(pose.Flat,0,1);
                shoulder=Mix(shoulder,B(3,near?-54:-22,near?-70:-113),side);
                reach=Vector2.Lerp(reach,near?new(-151,-161+42*lift):new(-63,-183+44*lift),side);
                width-=(near?.06f:.26f)*side;
            }
            if(roll>0)
            {
                // Fold along the outside of the coiled torso, inside the roll arc.
                shoulder=Mix(shoulder,B(3,53,-28),roll);
                reach=Vector2.Lerp(reach,new(-65,176),roll);
                width-=.19f*roll;
            }
            Feather(shoulder,reach,width,near?nearOpacity:1-roll,sign);
        }
    }

    private void Feather(PointF root,Vector2 reach,float width,float opacity,int sign)
    {
        // The rounded root and all three lobes use the same moving local axes.
        var along=reach/210;
        var across=Unit(new Vector2(-reach.Y,reach.X))*(sign*width);
        PointF W(float x,float y)=>OffsetRoot(root,x*along.X+y*across.X,x*along.Y+y*across.Y);
        using var white=new SolidBrush(Fade(Color.White,opacity));
        using var border=Stroke(Fade(look.Line,opacity),8);
        using var lilac=Stroke(Fade(Color.FromArgb(182,181,222),opacity),6);
        using var wing=new GraphicsPath();
        wing.AddBezier(W(2,-30),W(43,-49),W(210,-76),W(210,-21));
        wing.AddBezier(W(210,-21),W(210,-3),W(186,16),W(155,22));
        wing.AddBezier(W(155,22),W(178,46),W(126,66),W(85,54));
        wing.AddBezier(W(85,54),W(90,78),W(29,71),W(0,34));
        wing.AddBezier(W(0,34),W(-15,13),W(-18,-16),W(2,-30));
        g.FillPath(white,wing);
        g.DrawBezier(lilac,W(155,22),W(136,26),W(120,26),W(103,24));
        g.DrawBezier(lilac,W(85,54),W(74,51),W(60,45),W(50,37));
        g.DrawPath(border,wing);
    }

    private void StarCape(List<PointF> rim)
    {
        float show=1-Math.Clamp(pose.Flat+pose.Peek+pose.Dizzy,0,1);
        if(show<=.02f)return;
        float side=pose.Has("outing")?0:Math.Clamp(pose.Side,0,1);
        int mid=80+(int)MathF.Round(9*side);
        var across=Unit(V(rim[mid-3])-V(rim[mid+3]));
        var down=new Vector2(-across.Y,across.X);
        var anchor=V(rim[mid]);
        float width=1-.24f*pose.Hang-.26f*side;
        float drop=Math.Min(1-.34f*pose.Hang-.47f*side,Math.Clamp((978-anchor.Y)/90,0,1));
        if(drop<.1f)return;
        var saved=ProtectPaws();
        PointF Q(float x,float y)=>P(anchor+across*x*width+down*(y*drop-.0012f*x*x));
        using var silk=new SolidBrush(Fade(Color.White,show));
        using var edge=Stroke(Fade(FeatherInk,show),6);
        using var seam=Stroke(Fade(Color.FromArgb(181,168,228),show),6);
        for(int sign=-1;sign<=1;sign+=2)
        {
            PointF R(float x,float y)=>Q(x*sign,y);
            using var lapel=new GraphicsPath();
            lapel.AddBezier(R(0,1),R(43,1),R(80,-2),R(104,2));
            lapel.AddBezier(R(104,2),R(104,18),R(100,33),R(87,37));
            lapel.AddBezier(R(87,37),R(87,51),R(74,58),R(63,56));
            lapel.AddLine(R(63,56),R(34,87));
            lapel.AddLine(R(34,87),R(0,10));lapel.CloseFigure();
            g.FillPath(silk,lapel);g.DrawPath(edge,lapel);
            g.DrawBezier(seam,R(91,11),R(90,35),R(72,43),R(58,44));
            g.DrawLine(seam,R(58,44),R(34,69));
        }
        using var trim=Stroke(Fade(Honey,show),5);
        using var gold=new SolidBrush(Fade(Pearl,show));
        var star=new[]{Q(0,-10),Q(9,6),Q(25,4),Q(19,18),Q(27,27),Q(10,30),
            Q(0,46),Q(-10,30),Q(-27,27),Q(-19,18),Q(-25,4),Q(-9,6)};
        g.FillPolygon(gold,star);g.DrawPolygon(trim,star);
        g.DrawLine(trim,Q(0,55),Q(0,72));
        g.FillEllipse(gold,Box(Q(0,60),5,7));
        g.Restore(saved);
    }

    private void LilacTail(List<PointF> a,List<PointF> b,List<PointF> cap,int begin,PointF[] shell)
    {
        var saved=g.Save();
        using var clip=new GraphicsPath();
        clip.AddPolygon(shell);
        g.SetClip(clip,CombineMode.Intersect);
        using var lilac=new SolidBrush(look.Mark);
        g.FillPolygon(lilac,shell);
        PointF S(int i,float t)=>Mix(a[i-begin],b[i-begin],t);
        FadeTailRoot(begin,S);
        // Tie the white undercoat and its two points to the moving ribbon cross-sections.
        var stripe=new List<PointF>(148);
        for(int i=begin;i<=60;i++)stripe.Add(S(i,0));
        stripe.AddRange(cap.Take(11));
        for(int i=60;i>=begin;i--)
        {
            float width=i switch {60=>.5f,59=>.56f,58=>.64f,57=>.4f,56=>.48f,55=>.56f,54=>.34f,_=>.25f};
            stripe.Add(S(i,width*Math.Clamp((i-12)/19f,0,1)));
        }
        g.FillPolygon(Brushes.White,stripe.ToArray());
        g.Restore(saved);
    }
}
