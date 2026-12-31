using System.Drawing;


namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // Glass jar in local units, with the straw socket at the origin.
    private void MilkJar(PointF socket,float scale,float angle,PointF? mouth=null)
    {
        var state=g.Save();
        g.TranslateTransform(socket.X,socket.Y);
        g.RotateTransform(angle);
        g.ScaleTransform(scale,scale);
        using var ink=Stroke(Black,13);
        using var glass=new SolidBrush(Color.FromArgb(196,226,239));
        using var lid=new SolidBrush(Color.FromArgb(255,198,82));
        using var red=new SolidBrush(Color.FromArgb(227,69,59));
        using var body=new GraphicsPath();
        body.AddBezier(-94,26,-95,92,-151,66,-151,158);
        body.AddLine(-151,158,-151,331);
        body.AddBezier(-151,331,-151,392,-133,398,0,398);
        body.AddBezier(0,398,133,398,151,392,151,331);
        body.AddLine(151,331,151,158);
        body.AddBezier(151,158,151,66,94,92,94,26);
        body.CloseFigure();
        g.FillPath(glass,body);
        using var milk=new GraphicsPath();
        milk.AddBezier(-133,129,-51,160,52,100,133,128);
        milk.AddLine(133,128,133,332);
        milk.AddBezier(133,332,133,376,126,380,0,380);
        milk.AddBezier(0,380,-126,380,-133,376,-133,332);
        milk.CloseFigure();
        g.FillPath(Brushes.White,milk);
        g.DrawPath(ink,body);
        using var cap=new GraphicsPath();
        cap.AddBezier(-107,0,-131,0,-131,53,-107,53);
        cap.AddLine(-107,53,107,53);
        cap.AddBezier(107,53,131,53,131,0,107,0);
        cap.CloseFigure();
        g.FillPath(lid,cap);
        g.DrawPath(ink,cap);
        using var band=Stroke(red.Color,18);
        g.DrawLine(band,-92,67,92,67);
        // A paw seal stays legible without tiny lettering at tray scale.
        g.FillEllipse(red,-48,248,96,67);
        for(int i=-1;i<=1;i++)g.FillEllipse(red,54*i-20,188+21*Math.Abs(i),40,45);
        g.Restore(state);
        if(mouth is not PointF lip)return;
        using var edge=Stroke(Black,14);
        using var fill=Stroke(red.Color,7);
        g.DrawLine(edge,socket,lip);
        g.DrawLine(fill,socket,lip);
    }

    private void GroundMilk()=>SipMilk(At(10),pose.Sip,true);

    private void SipMilk(PointF lip,float phase,bool pull)
    {
        // The straw stays vertical. Its tip, not the can centre, meets the lip.
        float t=Math.Clamp(phase,0,1);
        // Fit the jar below the unchanged jaw, including ledge poses.
        float size=Math.Clamp((988-lip.Y)/506f,.05f,pull?.34f:.43f);
        float drop=Math.Max(0,990-lip.Y-490*size)*(1-t);
        var socket=Offset(lip,0,88*size+Math.Min(88,drop));
        MilkJar(socket,size,0,Offset(socket,0,-88*size));
    }
}
