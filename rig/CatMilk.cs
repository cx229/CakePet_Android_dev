using System.Drawing;


namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // The origin is the straw tip. Include the bottom outline in the fit.
    private const float TeaHeight=520;

    private void BubbleTea(PointF tip,float scale)
    {
        var state=g.Save();
        g.TranslateTransform(tip.X,tip.Y);
        g.ScaleTransform(scale,scale);
        using var ink=Stroke(Black,Math.Clamp(look.Stroke,9,14));
        using var tea=new SolidBrush(Color.FromArgb(255,209,157));
        using var yellow=new SolidBrush(Color.FromArgb(255,228,88));
        using var coral=new SolidBrush(Color.FromArgb(255,83,69));
        using var pearl=new SolidBrush(Color.FromArgb(65,32,16));

        using var cup=new GraphicsPath();
        cup.AddLine(-116,164,-84,498);
        cup.AddBezier(-84,498,-83,511,-78,513,-64,513);
        cup.AddLine(-64,513,64,513);
        cup.AddBezier(64,513,78,513,83,511,84,498);
        cup.AddLine(84,498,116,164);
        cup.CloseFigure();
        g.FillPath(tea,cup);
        // Omit subpixel reflections at desktop feeding sizes.
        using var view=g.Transform;
        if(Math.Abs(view.Elements[0])*270>=32)
        {
            using var foam=Stroke(Color.FromArgb(255,247,230),10);
            g.DrawBezier(foam,-110,190,-52,175,36,206,110,190);
            using var shine=Stroke(Paper,11);
            g.DrawBezier(shine,-79,211,-88,218,-91,228,-91,239);
        }
        g.DrawPath(ink,cup);

        // Four toes and a single pad, printed directly on the cup.
        g.FillEllipse(coral,-56,276,26,29);
        g.FillEllipse(coral,-29,254,26,30);
        g.FillEllipse(coral,3,254,26,30);
        g.FillEllipse(coral,30,276,26,29);
        using var pad=new GraphicsPath();
        pad.AddBezier(-35,331,-35,312,-15,291,0,291);
        pad.AddBezier(0,291,15,291,35,312,35,331);
        pad.AddBezier(35,331,35,353,13,341,0,341);
        pad.AddBezier(0,341,-13,341,-35,353,-35,331);
        g.FillPath(coral,pad);

        for(int x=-26;x<=26;x+=52)g.FillEllipse(pearl,x-20,409,40,40);
        for(int x=-52;x<=52;x+=52)g.FillEllipse(pearl,x-20,454,40,40);

        using var lid=new GraphicsPath();
        lid.AddLine(-98,115,98,115);
        lid.AddBezier(98,115,107,115,112,121,113,131);
        lid.AddBezier(113,131,129,131,130,143,131,154);
        lid.AddBezier(131,154,131,166,124,170,113,170);
        lid.AddLine(113,170,-113,170);
        lid.AddBezier(-113,170,-124,170,-131,166,-131,154);
        lid.AddBezier(-131,154,-130,143,-129,131,-113,131);
        lid.AddBezier(-113,131,-112,121,-107,115,-98,115);
        lid.CloseFigure();
        g.FillPath(yellow,lid);
        g.FillRectangle(coral,-125,153,250,13);
        g.DrawPath(ink,lid);

        using var straw=new GraphicsPath();
        float top=ink.Width/2;
        straw.AddArc(-20,top,20,20,180,90);
        straw.AddArc(0,top,20,20,270,90);
        straw.AddArc(0,111,20,20,0,90);
        straw.AddArc(-20,111,20,20,90,90);
        straw.CloseFigure();
        g.FillPath(Brushes.White,straw);
        for(int y=26;y<=78;y+=52)
            g.FillPolygon(coral,new PointF[]{new(-20,y+23),new(20,y),new(20,y+25),new(-20,y+48)});
        g.DrawPath(ink,straw);
        g.Restore(state);
    }

    private void SipTea(PointF lip,float phase,bool pull)
    {
        // Keep the whole cup below the lip, even on a low ledge. At full
        // contact the tip follows the jaw exactly through both swallow keys.
        float room=Math.Max(0,990-lip.Y);
        float size=Math.Min(room/TeaHeight,pull?.34f:.43f);
        if(size<=0)return;
        float drop=Math.Min(88,room-TeaHeight*size)*(1-Math.Clamp(phase,0,1));
        BubbleTea(Offset(lip,0,drop),size);
    }
}
