using System.Drawing;
using System.Numerics;
using System.Text;

namespace CakePet.Windows.CursorRig;

// Small drawing vocabulary shared by the ported surfaces. Each draw emits a path
// in local coordinates and its world transform. Android owns rasterization.
internal class Disposable:IDisposable { public void Dispose(){} }
internal enum LineJoin{Round}
internal enum LineCap{Round}
internal enum FillMode{Alternate,Winding}
internal enum CombineMode{Intersect,Exclude}
internal enum MatrixOrder{Prepend}
internal enum LinearGradientMode{Vertical}
internal class Brush(Color c):Disposable { public Color Color=c; }
internal sealed class SolidBrush(Color c):Brush(c);
internal sealed class Pen(Color c,float width):Brush(c)
{
    public float Width=width;
    public LineJoin LineJoin;
    public LineCap StartCap,EndCap;
}
internal static class Brushes
{
    public static readonly Brush Azure=new(Color.Azure),Cornsilk=new(Color.Cornsilk),White=new(Color.White),Black=new(Color.Black),
        HotPink=new(Color.HotPink),Gold=new(Color.Gold),SaddleBrown=new(Color.SaddleBrown),LemonChiffon=new(Color.LemonChiffon);
}
internal sealed class ColorBlend {public float[] Positions=[];public Color[] Colors=[];}
internal sealed class LinearGradientBrush(PointF a,PointF b,Color c,Color d):Brush(c)
{
    public PointF A=a,B=b;
    public Matrix Transform {set {
        PointF Map(PointF p){var v=Vector2.Transform(new Vector2(p.X,p.Y),value.M);return new(v.X,v.Y);}
        A=Map(A);B=Map(B);
    }}
    public ColorBlend InterpolationColors=new(){Positions=[0,1],Colors=[c,d]};
    public LinearGradientBrush(RectangleF r,Color c,Color d,LinearGradientMode _):this(new(r.X,r.Y),new(r.X,r.Bottom),c,d){}
}
internal sealed class Matrix(float a=1,float b=0,float c=0,float d=1,float x=0,float y=0):Disposable
{
    public float[] Elements=>[M.M11,M.M12,M.M21,M.M22,M.M31,M.M32];
    public Matrix3x2 M=new(a,b,c,d,x,y);
    public void Rotate(float angle)=>M=Matrix3x2.CreateRotation(angle*MathF.PI/180)*M;
}
internal sealed class GraphicsPath(FillMode fill=FillMode.Alternate):Disposable
{
    internal readonly FillMode Fill=fill;
    internal List<(int Op,PointF P)> Nodes=[];
    bool fresh;
    public void StartFigure()=>fresh=true;
    public void Reset(){Nodes.Clear();fresh=false;}
    public int PointCount=>Nodes.Count;
    public object Clone()=>new GraphicsPath(Fill){Nodes=[..Nodes]};
    public void CloseFigure(){if(Nodes.Count>0&&Nodes[^1].Op!=3)Nodes.Add((3,default));}
    void To(PointF p)
    {
        if(fresh||Nodes.Count==0||Nodes[^1].Op==3){Nodes.Add((0,p));fresh=false;}
        else if(p!=Nodes[^1].P)Nodes.Add((1,p));
    }
    public void AddLine(PointF a,PointF b){To(a);To(b);}
    public void AddLine(float x,float y,float u,float v)=>AddLine(new(x,y),new(u,v));
    public void AddBezier(PointF a,PointF b,PointF c,PointF d)
    {To(a);Nodes.Add((2,b));Nodes.Add((2,c));Nodes.Add((2,d));}
    public void AddBezier(float a,float b,float c,float d,float e,float f,float g,float h)=>
        AddBezier(new(a,b),new(c,d),new(e,f),new(g,h));
    public void AddBeziers(PointF[] points){for(int i=0;i+3<points.Length;i+=3)AddBezier(points[i],points[i+1],points[i+2],points[i+3]);}
    public void AddRectangle(RectangleF r)=>AddPolygon([new(r.Left,r.Top),new(r.Right,r.Top),new(r.Right,r.Bottom),new(r.Left,r.Bottom)]);
    public void AddPolygon(PointF[] p){CloseFigure();foreach(var q in p)To(q);CloseFigure();}
    public void AddPath(GraphicsPath other,bool connect)
    {
        if(other.Nodes.Count==0)return;
        var n=Nodes.Count;Nodes.AddRange(other.Nodes);
        if(connect&&n>0&&Nodes[n-1].Op!=3)Nodes[n]=(1,Nodes[n].P);
    }
    public void AddArc(float x,float y,float w,float h,float start,float sweep)
    {
        int count=Math.Max(1,(int)MathF.Ceiling(MathF.Abs(sweep)/90));
        float step=sweep*MathF.PI/180/count,k=4f/3*MathF.Tan(step/4);
        PointF Q(float a,float t)=>new(x+w*.5f*(1+MathF.Cos(a)-t*MathF.Sin(a)),y+h*.5f*(1+MathF.Sin(a)+t*MathF.Cos(a)));
        for(int i=0;i<count;i++){
            float a=start*MathF.PI/180+i*step,b=a+step;
            AddBezier(Q(a,0),Q(a,k),Q(b,-k),Q(b,0));
        }
    }
    public void AddEllipse(float x,float y,float w,float h){CloseFigure();AddArc(x,y,w,h,0,360);CloseFigure();}
    public void AddRoundedRectangle(RectangleF r,SizeF radius){
        float w=2*radius.Width,h=2*radius.Height;
        AddArc(r.Left,r.Top,w,h,180,90);AddArc(r.Right-w,r.Top,w,h,270,90);
        AddArc(r.Right-w,r.Bottom-h,w,h,0,90);AddArc(r.Left,r.Bottom-h,w,h,90,90);CloseFigure();
    }
    public void AddEllipse(RectangleF r)=>AddEllipse(r.X,r.Y,r.Width,r.Height);
    public void Transform(Matrix m){
        for(int i=0;i<Nodes.Count;i++){
            var (op,p)=Nodes[i];var v=Vector2.Transform(new(p.X,p.Y),m.M);Nodes[i]=(op,new(v.X,v.Y));
        }
    }
    public RectangleF GetBounds(){
        var q=Nodes.Where(x=>x.Op!=3).Select(x=>x.P).ToArray();
        return q.Length==0?default:RectangleF.FromLTRB(q.Min(p=>p.X),q.Min(p=>p.Y),q.Max(p=>p.X),q.Max(p=>p.Y));
    }
    public void Reverse(){
        var old=Nodes;Nodes=[];
        for(int n=0;n<old.Count;){
            int end=n+1;while(end<old.Count&&old[end].Op is 1 or 2)end++;
            Nodes.Add((0,old[end-1].P));
            for(int j=end-1;j>n;j--)Nodes.Add((old[j].Op,old[j-1].P));
            if(end<old.Count&&old[end].Op==3){CloseFigure();end++;}
            n=end;
        }
    }
}
internal record GraphicsState(Matrix3x2 M);
internal sealed class Graphics:Disposable
{
    [ThreadStatic] internal static BinaryWriter Output=null!;
    static BinaryWriter W=>Output;
    Matrix3x2 m=Matrix3x2.Identity;
    public Matrix Transform {set=>m=value.M;get=>new(){M=m};}
    public void ResetTransform()=>m=Matrix3x2.Identity;
    public void MultiplyTransform(Matrix t,MatrixOrder order=MatrixOrder.Prepend)=>m=t.M*m;
    public void RotateTransform(float a)=>m=Matrix3x2.CreateRotation(a*MathF.PI/180)*m;
    public void ScaleTransform(float x,float y)=>m=Matrix3x2.CreateScale(x,y)*m;
    public void TranslateTransform(float x,float y)=>m=Matrix3x2.CreateTranslation(x,y)*m;
    public GraphicsState Save(){W.Write(1);return new(m);}
    public void Restore(GraphicsState s){m=s.M;W.Write(2);}
    void Begin(int id){
        W.Write(id);W.Write(m.M11);W.Write(m.M21);W.Write(m.M31);W.Write(m.M12);W.Write(m.M22);W.Write(m.M32);
    }
    static void Pt(PointF p){W.Write(p.X);W.Write(p.Y);}
    static void Str(string s){var b=Encoding.UTF8.GetBytes(s);W.Write(b.Length);W.Write(b);}
    public void Picture(string key,float width,long time,int tint,int edge,bool center){
        Begin(6);Str(key);W.Write(width);W.Write(time);W.Write(tint);W.Write(edge);W.Write(center?1:0);
    }
    public void Text(string text,float x,float y,float size,Color c,Color? halo,float tilt){
        Begin(7);Str(text);W.Write(x);W.Write(y);W.Write(size);W.Write(c.ToArgb());W.Write(halo?.ToArgb()??0);W.Write(tilt);
    }
    public static void Raster(byte[] data){W.Write(8);W.Write(data.Length);W.Write(data);}
    void Shape(GraphicsPath p,Brush? b,int op=3){
        Begin(op);
        if(b!=null){
            W.Write(b.Color.ToArgb());W.Write(b is Pen pen?pen.Width:0);
            if(b is LinearGradientBrush grad){
                var stops=grad.InterpolationColors;W.Write(stops.Colors.Length);Pt(grad.A);Pt(grad.B);
                foreach(var c in stops.Colors)W.Write(c.ToArgb());
                foreach(var f in stops.Positions)W.Write(f);
            }else W.Write(0);
        }
        W.Write((int)p.Fill);W.Write(p.Nodes.Count);
        foreach(var n in p.Nodes){W.Write(n.Op);Pt(n.P);}
    }
    public void SetClip(RectangleF r,CombineMode mode){
        using var p=new GraphicsPath();p.AddPolygon([new(r.Left,r.Top),new(r.Right,r.Top),new(r.Right,r.Bottom),new(r.Left,r.Bottom)]);SetClip(p,mode);
    }
    public void DrawRectangle(Pen b,float x,float y,float w,float h)=>FillRectangle(b,x,y,w,h);
    public void DrawCurve(Pen b,PointF[] q){
        using var p=new GraphicsPath();
        PointF T(int i,float sign){
            var a=q[Math.Max(i-1,0)];var c=q[Math.Min(i+1,q.Length-1)];
            return new(q[i].X+(c.X-a.X)*sign/6,q[i].Y+(c.Y-a.Y)*sign/6);
        }
        for(int i=1;i<q.Length;i++)p.AddBezier(q[i-1],T(i-1,1),T(i,-1),q[i]);DrawPath(b,p);
    }
    public void SetClip(GraphicsPath p,CombineMode mode)=>Shape(p,null,mode==CombineMode.Intersect?4:5);
    public void FillPath(Brush b,GraphicsPath p)=>Shape(p,b);
    public void DrawPath(Pen b,GraphicsPath p)=>Shape(p,b);
    public void FillPolygon(Brush b,PointF[] q){var p=new GraphicsPath();p.AddPolygon(q);Shape(p,b);}
    public void DrawPolygon(Pen b,PointF[] q)=>FillPolygon(b,q);
    public void DrawLines(Pen b,PointF[] q){var p=new GraphicsPath();for(int i=1;i<q.Length;i++)p.AddLine(q[i-1],q[i]);Shape(p,b);}
    public void DrawLine(Pen b,PointF a,PointF d)=>DrawLines(b,[a,d]);
    public void DrawLine(Pen b,float x,float y,float u,float v)=>DrawLine(b,new(x,y),new(u,v));
    public void DrawBezier(Pen b,PointF a,PointF c,PointF d,PointF e){var p=new GraphicsPath();p.AddBezier(a,c,d,e);Shape(p,b);}
    public void DrawBezier(Pen b,float x,float y,float u,float v,float z,float w,float h,float i)=>DrawBezier(b,new(x,y),new(u,v),new(z,w),new(h,i));
    public void FillEllipse(Brush b,RectangleF r){var p=new GraphicsPath();p.AddEllipse(r);Shape(p,b);}
    public void FillEllipse(Brush b,float x,float y,float w,float h)=>FillEllipse(b,new(x,y,w,h));
    public void DrawEllipse(Pen b,RectangleF r)=>FillEllipse(b,r);
    public void DrawEllipse(Pen b,float x,float y,float w,float h)=>FillEllipse(b,x,y,w,h);
    public void FillRectangle(Brush b,float x,float y,float w,float h)=>FillPolygon(b,[new(x,y),new(x+w,y),new(x+w,y+h),new(x,y+h)]);
    public void DrawArc(Pen b,RectangleF r,float a,float s){var p=new GraphicsPath();p.AddArc(r.X,r.Y,r.Width,r.Height,a,s);Shape(p,b);}
    public void FillClosedCurve(Brush b,PointF[] q){
        var p=new GraphicsPath();
        PointF T(int i,float k){
            int n=q.Length;var a=q[(i+n-1)%n];var c=q[(i+1)%n];var d=q[i%n];
            return new(d.X+(c.X-a.X)*k/6,d.Y+(c.Y-a.Y)*k/6);
        }
        for(int i=0;i<q.Length;i++)p.AddBezier(q[i],T(i,1),T(i+1,-1),T(i+1,0));
        p.CloseFigure();Shape(p,b);
    }
    public void DrawClosedCurve(Pen b,PointF[] q)=>FillClosedCurve(b,q);
}

internal static class Pens { public static readonly Pen White=new(Color.White,1); }
