using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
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
        if(look.TipStyle=="short")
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
        using var cream=new SolidBrush(look.TipStyle=="angular"?look.Mark:Color.FromArgb(239,237,246));
        g.FillPolygon(cream,patch.ToArray());
    }
}
