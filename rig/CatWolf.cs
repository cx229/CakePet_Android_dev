using System.Drawing;

using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private static readonly Color WolfCream=Color.FromArgb(242,234,249);

    // Sculpt the actual cheek edge, keeping the ink and fill on the same rim.
    private void WolfCheeks(List<PointF> rim)
    {
        ReadOnlySpan<float> fringe=[0,4,20,15,1,4,16,11,0,6,4,0];
        for(int i=0;i<fringe.Length;i++)
        {
            int r=48+i,l=112-i;
            var delta=Vector2.TransformNormal(new Vector2(fringe[i],0),bones[5]);
            rim[r]=P(V(rim[r])+delta);
            rim[l]=P(V(rim[l])-delta);
        }
    }

    private void WolfHeadColors(GraphicsPath skin)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var cream=new SolidBrush(WolfCream);
        // Only the crest follows the gaze. Close the upper half-ellipse
        // below the lowest chin so the face outline defines its bottom.
        var eyes=(pose.Joint(8)+pose.Joint(9))*.5f;
        const float baseY=160;
        float top=Math.Min(baseY-1,eyes.Y-6-36*Math.Clamp(pose.Gaze,0,1));
        var head=bones[5];
        using var skull=new Matrix(head.M11,head.M12,head.M21,head.M22,head.M31,head.M32);
        using var muzzle=new GraphicsPath();
        muzzle.AddArc(eyes.X-108,top,216,2*(baseY-top),180,180);
        muzzle.CloseFigure();
        muzzle.Transform(skull);
        g.FillPath(cream,muzzle);
        for(int ear=6;ear<=7;ear++)
        {
            PointF E(float x,float y)=>At(ear,ear==6?-x:x,y);
            using var shade=new SolidBrush(ear==6?Color.FromArgb(161,143,185):Color.FromArgb(117,138,193));
            g.FillPolygon(shade,new[]{E(2,-75),E(59,30),E(6,3)});
        }
        g.Restore(state);
    }

    private void FineStripes(GraphicsPath skin,int joint)
    {
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        if(joint==5)
        {
            using var stripe=Stroke(look.Mark,24);
            for(int i=-1;i<=1;i++)
                g.DrawLine(stripe,At(5,43*i,-159),At(5,43*i,look.Visor?-105:-74-5*Math.Abs(i)));
        }
        else
        {
            // Shoulder bars curve over the back. Keep the belly unmarked.
            float side=Math.Clamp(pose.Side+pose.Peek+pose.Hang+pose.Dizzy,0,1);
            using var stripe=Stroke(Fade(look.Mark,side),21);
            for(int i=0;i<3;i++)
            {
                float x=-53+i*56;
                g.DrawBezier(stripe,B(1,x,-210),B(1,x-4,-150),B(1,x+26,-91),B(1,x+17,-53));
            }
            using var shortBar=Stroke(look.Mark,13);
            for(int sign=-1;sign<=1;sign+=2)
            for(int i=0;i<2;i++)
                g.DrawLine(shortBar,B(1,sign*210,-10+i*25),B(1,sign*148,-3+i*25));
        }
        g.Restore(state);
    }

    private void WolfAccessories()
    {
        PointF H(float x,float y)=>At(5,x,y);
        using var whisker=Stroke(look.Line,5);
        if(look.Wolf)foreach(int s in new[]{-1,1})
            g.DrawBezier(whisker,H(176*s,44),H(193*s,43),H(210*s,46),H(229*s,54));

        // Leave extra room above both eyelids on upward gaze.
        float lift=pose.Gaze*49+38*pose.HeadPitch-6;
        if(look.Visor)
        {
            var state=g.Save();
            var m=bones[5];
            using var skull=new Matrix(m.M11,m.M12,m.M21,m.M22,m.M31,m.M32);
            g.MultiplyTransform(skull,MatrixOrder.Prepend);
            g.TranslateTransform(0,-lift);
            // Raise and shallow the lens together during a bite.
            g.ScaleTransform(1,1-.13f*pose.Gaze);
            using var strap=Stroke(Color.FromArgb(68,55,105),16);
            g.DrawLine(strap,-126,-83,-176,-57+lift);
            g.DrawLine(strap,126,-83,176,-57+lift);
            using var lens=new GraphicsPath();
            lens.AddBezier(-137,-90,-137,-117,137,-117,137,-90);
            lens.AddBezier(137,-90,135,-23,55,-9,13,-50);
            lens.AddBezier(13,-50,5,-57,-5,-57,-13,-50);
            lens.AddBezier(-13,-50,-55,-9,-135,-23,-137,-90);
            using var glass=new LinearGradientBrush(new PointF(-139,0),new PointF(139,-56),Color.White,Color.White);
            glass.InterpolationColors=new ColorBlend
            {
                Positions=[0,.09f,.16f,.35f,.42f,.48f,.74f,.82f,.94f,1],
                Colors=[Color.White,Color.FromArgb(161,182,243),Color.FromArgb(214,231,255),
                    Color.FromArgb(159,168,228),Color.White,Color.FromArgb(184,174,223),
                    Color.FromArgb(190,155,224),Color.FromArgb(246,178,190),Color.White,Color.White]
            };
            using var edge=Stroke(Color.FromArgb(65,53,98),9);
            g.FillPath(glass,lens);
            g.DrawPath(edge,lens);
            g.Restore(state);
        }
        if(!look.Wolf)return;
        // Blue lock by the left temple. Follow the ear as it folds.
        var basePoint=Mix(At(6,-40,37),H(-157,-65),.5f);
        PointF T(float x,float y)=>P(V(basePoint)+Vector2.TransformNormal(new Vector2(x,y),bones[6]));
        using var lockPath=new GraphicsPath();
        lockPath.AddBezier(T(7,-3),T(-10,14),T(-36,11),T(-61,0));
        lockPath.AddBezier(T(-61,0),T(-65,67),T(-6,66),T(7,-3));
        using var blue=new SolidBrush(Color.FromArgb(151,185,223));
        using var rim=Stroke(Color.FromArgb(103,138,181),7);
        g.FillPath(blue,lockPath);
        g.DrawPath(rim,lockPath);
    }

    // Shared blink, joy, low mood and roll keys take precedence over the
    // low rectangular lid. Mirror the outer corner, not the line of sight.
    private void WolfEye(int joint,float open)
    {
        float h=41*open,sign=joint==8?-1:1;
        using var socket=new GraphicsPath();
        socket.AddLine(-37,-h,37,-h);
        socket.AddBezier(37,-h,37,h*.4f,40,h,0,h);
        socket.AddBezier(0,h,-40,h*.98f,-37,h*.4f,-37,-h);
        using var dark=new SolidBrush(look.Pupil);
        using var light=new SolidBrush(look.Iris);
        using var cyan=new SolidBrush(look.Glint);
        using var edge=Stroke(look.EyeRim,5);
        using var brow=Stroke(look.Line,12);
        g.FillPath(dark,socket);
        var state=g.Save();
        g.SetClip(socket,CombineMode.Intersect);
        g.FillEllipse(light,-50,h*.09f,100,h*1.6f);
        float offset=8*pose.Gaze-sign*8*pose.Hang;
        var delta=OffsetEye(joint,Expression(joint,pose.Eyes));
        float shine=pose.Eyes?.ForJoint(joint).Shine??1;
        g.FillEllipse(cyan,offset+delta.X-12*shine,delta.Y-h,24*shine,h*.58f*shine);
        g.Restore(state);
        g.DrawPath(edge,socket);
        g.DrawLine(brow,-37*sign,-h,54*sign,-h);
        using var tip=Stroke(look.Line,7);
        g.DrawBezier(tip,51*sign,-h,56*sign,-h,57*sign,-h+4,57*sign,-h+12);
    }

    private void FineTail(List<PointF> a,List<PointF> b,int begin,PointF[] shell)
    {
        var state=g.Save();
        using var clip=new GraphicsPath();
        clip.AddPolygon(shell);
        g.SetClip(clip,CombineMode.Intersect);
        using var pale=new SolidBrush(look.StripeTip);
        int n=Math.Max(0,50-begin);
        var cap=a.Skip(n).Concat(shell.Skip(a.Count).Take(shell.Length-2*a.Count))
            .Concat(b.Skip(n).Reverse()).ToArray();
        g.FillPolygon(pale,cap);
        using var stripe=Stroke(look.Mark,20);
        foreach(int link in new[]{16,27,38})
        {
            int i=link-begin;
            if(i<0)continue;
            var top=pose.TailFront>.5f?b:a;
            var under=pose.TailFront>.5f?a:b;
            g.DrawLine(stripe,top[i],Mix(top[i+2],under[i+2],.54f));
        }
        g.Restore(state);
    }

    private void WolfSock(GraphicsPath pawShape,Func<float,float,PointF> q,float amount,bool seated=false)
    {
        var state=g.Save();
        g.SetClip(pawShape,CombineMode.Intersect);
        using var tip=new SolidBrush(Fade(look.FineStripes?look.StripeTip:WolfCream,amount));
        float top=seated?-75:-8;
        g.FillPolygon(tip,new[]{q(-70,top),q(70,top),q(70,70),q(-70,70)});
        if(look.FineStripes)
        {
            using var band=Stroke(Fade(look.Mark,amount),13);
            for(int i=0;i<2;i++)g.DrawLine(band,q(-22,top-20-i*24),q(20,top-16-i*24));
        }
        g.Restore(state);
    }
}
