using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private void MarchEye(int joint,float open,string style)
    {
        using var eyeShine=new SolidBrush(look.Glint);
        var state=g.Save();
        g.ScaleTransform(1,open);
        using var ring=new GraphicsPath();
        ring.AddEllipse(-54,-58,108,116);
        using var sky=new LinearGradientBrush(new PointF(0,-55),new PointF(0,40),
            look.Gradient?look.IrisTop:look.Iris,look.Iris);
        using var plum=new SolidBrush(look.Pupil);
        using var edge=Stroke(look.EyeLine,6);
        g.FillPath(sky,ring);
        var clip=g.Save();
        g.SetClip(ring,CombineMode.Intersect);
        var settings=pose.Eyes?.ForJoint(joint);
        float size=settings?.Pupil??1,shine=settings?.Shine??1;
        var offset=OffsetEye(joint,style);
        float x=(joint==8?12:-12)+offset.X+13*pose.Gaze,y=offset.Y-9*pose.Gaze;
        var pupil=Box(new(x,y),45*size,59*size);
        g.FillEllipse(plum,pupil);
        if(shine>0)
        {
            using var mask=new GraphicsPath();
            mask.AddEllipse(pupil);
            g.SetClip(mask,CombineMode.Intersect);
            PointF S(float dx,float dy)=>new(x+shine*(dx-.15f*dy),y+shine*(dy+.15f*dx));
            g.FillPolygon(eyeShine,new[]{S(0,-30),S(10,-10),S(26,0),S(10,10),
                S(0,30),S(-10,10),S(-26,0),S(-10,-10)});
        }
        g.Restore(clip);
        g.DrawPath(edge,ring);
        g.Restore(state);
    }

    private void IceFlower()
    {
        var center=Mix(At(5,-153,-101),At(6,-14,22),.64f);
        PointF F(float x,float y)=>P(V(center)+Vector2.TransformNormal(
            new Vector2(x+.24f*y,y-.24f*x-15*pose.Gaze),bones[5]));
        using var edge=Stroke(Color.FromArgb(167,83,122),6);
        using var pink=new SolidBrush(Color.FromArgb(255,202,225));
        using var blue=new SolidBrush(Color.FromArgb(158,235,253));
        void Bloom(float r,Brush fill,Pen? outline=null)
        {
            using var flower=new GraphicsPath();
            for(int i=0;i<4;i++)
            {
                PointF Q(float x,float y)=>i switch {
                    0=>F(x*r,y*r),1=>F(-y*r,x*r),2=>F(-x*r,-y*r),_=>F(y*r,-x*r)};
                flower.AddBezier(Q(-.35f,-.35f),Q(-.62f,-1.26f),Q(.62f,-1.26f),Q(.35f,-.35f));
            }
            flower.CloseFigure();
            g.FillPath(fill,flower);
            if(outline!=null)g.DrawPath(outline,flower);
        }
        Bloom(64,Brushes.White,edge);Bloom(44,pink);Bloom(31,blue);
        g.FillEllipse(Brushes.White,Box(center,8,8));
    }

    // Share the console's top bite edge and trajectory. The lens stays below the jaw.
    private void MarchCamera()
    {
        using var ink=Stroke(Color.FromArgb(37,58,90),10);
        using var seam=Stroke(Color.FromArgb(29,123,162),6);
        using var shell=new SolidBrush(Color.FromArgb(82,214,240));
        using var grip=new SolidBrush(Color.FromArgb(45,184,222));
        using var glass=new SolidBrush(Color.FromArgb(41,47,76));
        using var gleam=new SolidBrush(Color.FromArgb(179,182,227));
        using var body=new GraphicsPath();
        body.AddArc(-134,-80,36,36,180,90);
        body.AddArc(108,-80,36,36,270,90);
        body.AddArc(108,80,36,36,0,90);
        body.AddArc(-134,80,36,36,90,90);
        body.CloseFigure();
        g.FillPath(shell,body);g.DrawPath(ink,body);
        g.DrawLine(seam,-102,-59,115,-59);
        using var hand=new GraphicsPath();
        hand.AddLine(-156,-41,-95,-41);
        hand.AddBezier(-95,-41,-86,-4,-127,11,-94,61);
        hand.AddLine(-94,61,-94,116);hand.AddLine(-94,116,-156,116);hand.CloseFigure();
        g.FillPath(grip,hand);g.DrawPath(ink,hand);
        g.FillRectangle(glass,-136,-25,12,23);
        g.FillRectangle(Brushes.White,-77,-42,22,14);
        g.FillRectangle(grip,99,-44,15,23);
        g.FillEllipse(Brushes.White,-46,-50,146,146);
        g.DrawEllipse(ink,-46,-50,146,146);
        g.FillEllipse(glass,-34,-38,122,122);
        g.FillRectangle(gleam,7,3,40,40);
        g.FillEllipse(Brushes.White,51,-17,12,12);
    }

    private static readonly float[] BrushVolume=[0,0,.23f,.81f,1,.71f,-.61f];

    // Local tangent and half-width define the tuft even when the whole animal
    // is inverted. Keep 20 cap sections for markings which index the tip.
    private static void BrushTip(Contour cap,PointF end,Vector2 tangent)
    {
        var a=V(cap.Points[0]);
        var half=(a-V(end))*.5f;
        var basePoint=a-half;
        var forward=tangent*Math.Min(half.Length()*1.87f,81);
        PointF Tip(float length,float side)
        {
            var p=basePoint+forward*length+half*side;
            return P(Vector2.Clamp(p,new(12),new(988)));
        }
        cap.To(Tip(.15f,.91f),Tip(.38f,.80f),Tip(.62f,.83f),4);
        cap.To(Tip(.59f,.67f),Tip(.51f,.52f),Tip(.43f,.42f),3);
        cap.To(Tip(.72f,.33f),Tip(.9f,.06f),Tip(1,-.31f),5);
        cap.To(Tip(.72f,-.22f),Tip(.39f,-.64f),Tip(.23f,-.72f),5);
        cap.To(Tip(.26f,-.81f),Tip(.32f,-.96f),Tip(.34f,-1.1f),2);
        cap.To(Tip(.20f,-1.04f),Tip(.08f,-1.06f),end,1);
    }

    private void PaleTailMark(List<PointF> a,List<PointF> b,List<PointF> cap,int begin)
    {
        // A broken diagonal in ribbon coordinates, shared by the two silhouettes.
        // A partially drawn lap tail can start beyond the entire marking.
        int left=Math.Max(0,44-begin),right=Math.Max(0,42-begin);
        var patch=new List<PointF>();
        for(int i=left;i<a.Count;i++)patch.Add(a[i]);
        patch.AddRange(cap);
        for(int i=b.Count-1;i>=right;i--)patch.Add(b[i]);
        PointF Across(int section,float t)
        {
            int i=Math.Max(0,section-begin);
            return Mix(a[i],b[i],t);
        }
        if(look.Xiao||look.Wanderer)
        {
            // A short, rounded sock following the tail, including partial lap passes.
            patch.Add(Across(42,.75f));
            patch.Add(Across(42,.50f));
            patch.Add(Across(43,.25f));
            using var tip=new SolidBrush(look.Mark);
            g.FillPolygon(tip,patch.ToArray());
            return;
        }
        patch.Add(Across(50,.72f));
        patch.Add(Across(39,.53f));
        patch.Add(Across(48,.30f));
        using var cream=new SolidBrush(look.March?look.Mark:Color.FromArgb(239,237,246));
        g.FillPolygon(cream,patch.ToArray());
    }
}
