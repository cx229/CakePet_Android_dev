using System.Drawing;

using System.Numerics;
using CakePet.Core;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private string Expression(int joint,EyeExpression? spec)
    {
        string? eye=joint==8?spec?.Left:spec?.Right;
        if(eye=="wink")return joint==8?"normal":"closed";
        if(eye!=null&&eye!="auto")return eye;
        if(pose.Dizzy>.5f)return "spiral";
        if(pose.Has("wait")&&Low)return "sad";
        if(pose.Has("joy"))return "smile";
        if(look.EyeStyle=="yuan")return Missed?"sad":"yuan";
        return "auto";
    }
    private float OpenAmount(string style,EyeExpression? value)=>style switch
    {
        "auto"=>Math.Max(0,1-pose.Blink)*(value?.Open??1),
        "half"=>.43f*(value?.Open??1),
        "closed" or "smile" or "sad" or "yuan"=>0,
        _=>value?.Open??1
    };
    private static bool Natural(string type)=>type is "normal" or "auto" or "half" or "closed" or "smile" or "sad" or "yuan" or "up" or "down" or "left" or "right";
    private PointF OffsetEye(int joint,string style)=>new((pose.Eyes?.ForJoint(joint).X??0)+(style switch{"left"=>-24,"right"=>24,_=>0}),
        (pose.Eyes?.ForJoint(joint).Y??0)+(style switch{"up"=>-26,"down"=>26,_=>0}));

    private bool PaintExpression(int joint,string style,bool accent,ref float open)
    {
        var spec=pose.Eyes?.ForJoint(joint);
        float sign=joint==8?-1:1;
        bool yuan=look.EyeStyle=="yuan";
        float t=pose.EyeProgress;
        string old=t<1?Expression(joint,pose.PreviousEyes):style;
        if(t<1&&Natural(style)&&Natural(old))
            open=open*t+OpenAmount(old,pose.PreviousEyes?.ForJoint(joint))*(1-t);
        else if(t<1&&spec?.Transition=="smooth")g.ScaleTransform(1,.35f+.65f*t);
        if(Natural(style))
        {
            if(open>=.16f)return false;
            // Y coordinates in eye space. With a 90-unit chord the smile rises just 3 units.
            (float inner,float outer,float curve) Lid(string type)=>type switch
            {
                "smile"=>yuan?(2,0,-3):(1.5f,1.5f,-4),
                "sad"=>(-4,4,-1.4f),
                "yuan"=>(1.5f,-1.5f,-3),
                _=>(0,0,0)
            };
            var a=Lid(old);var b=Lid(style);
            float inner=a.inner+(b.inner-a.inner)*t,outer=a.outer+(b.outer-a.outer)*t;
            float bend=a.curve+(b.curve-a.curve)*t-(spec?.Curve??0);
            float width=yuan?41:pose.Has("pat")?37:style=="sad"?40:style=="smile"?45:49;
            var start=new PointF(-sign*width,inner);var end=new PointF(sign*width,outer);
            var left=new PointF(-sign*width/3,(2*inner+outer)/3+bend);
            var right=new PointF(sign*width/3,(inner+2*outer)/3+bend);
            if(accent)EyeAccent(joint,new(width,outer),new(width*.7f,outer*.67f+inner*.33f+bend*.55f),
                new(width*.33f,outer*.5f+inner*.5f+bend*.75f),new(0,(outer+inner)/2+bend*.75f),14,28);
            using var lid=Stroke(look.EyeLine,yuan?22:16);
            g.DrawBezier(lid,start,left,right,end);
            return true;
        }
        using var ink=Stroke(look.EyeLine,15);
        using var outline=Stroke(look.EyeLine,line.Width);
        using var dot=new SolidBrush(style=="dot"?look.EyeLine:look.Pupil);
        if(style=="spiral")
        {
            var swirl=new PointF[42];
            for(int i=0;i<swirl.Length;i++)
            {
                float angle=i*.234f,r=4+1.41f*i;
                swirl[i]=new PointF(r*MathF.Cos(angle),1.04f*r*MathF.Sin(angle));
            }
            if(accent)EyeAccent(joint,swirl[27],swirl[29],swirl[31],swirl[33],28,23);
            g.DrawLines(outline,swirl);
            return true;
        }
        if(accent)EyeAccent(joint,new(43,16),new(36,38),new(20,46),new(0,46),14,24);
        switch(style)
        {
            case "squeeze":g.DrawLines(ink,new PointF[]{new(sign*39,-33),new(-sign*36,0),new(sign*39,33)});break;
            case "cross":g.DrawLine(ink,-33,-33,33,33);g.DrawLine(ink,-33,33,33,-33);break;
            case "dot":g.FillEllipse(dot,-13,-13,26,26);break;
            case "angry":
                using(var path=new GraphicsPath())
                {
                    path.AddLine(-50*sign,-12,48*sign,-48);
                    path.AddBezier(48*sign,-48,68*sign,55,-48*sign,81,-50*sign,-12);
                    g.FillPath(Brushes.White,path);g.DrawPath(outline,path);
                }
                break;
            case "heart":
                using(var heart=new GraphicsPath())
                {
                    heart.AddBezier(0,48,-95,-13,-29,-75,0,-29);
                    heart.AddBezier(0,-29,29,-75,95,-13,0,48);
                    g.FillPath(Brushes.HotPink,heart);g.DrawPath(outline,heart);
                }
                break;
            case "star":
                PointF[] points=new PointF[10];
                for(int i=0;i<10;i++){float r=i%2==0?54:25;points[i]=new(r*MathF.Sin(i*MathF.PI/5),-r*MathF.Cos(i*MathF.PI/5));}
                g.FillPolygon(Brushes.Gold,points);g.DrawPolygon(outline,points);break;
            case "tears" when spec is {Tears: >0}:
                // The outer corner is positive X in the template. Mirror it
                // in eye space so the bulge follows the head and the eyelid.
                g.ScaleTransform(sign,1);
                using(var rim=new GraphicsPath())
                {
                    rim.AddBeziers(spec.Tears==1?FullTearRim:TearRim(spec.Tears));
                    rim.CloseFigure();
                    g.FillPath(Brushes.White,rim);
                    g.DrawPath(outline,rim);
                }
                break;
            default:
                g.FillEllipse(Brushes.White,-47,-47,94,94);g.DrawEllipse(outline,-47,-47,94,94);
                if(style=="goofy")g.FillEllipse(dot,sign*15-18,sign*20-18,36,36);
                break;
        }
        return true;
    }

    // Cache the default contour, shared by both eyes and all coat presets.
    private static readonly PointF[] FullTearRim=TearRim(1);
    private static PointF[] TearRim(float strength)
    {
        // The two end points stay on the 47-unit circle. Interpolate the
        // remaining radii halfway between the two preview strengths.
        Span<Vector2> points=stackalloc Vector2[]
        {
            new(18.4f,43.3f),new(1,46),new(-18,48),new(-35,37),new(-46,22),
            new(-45,4),new(-47,-13),new(-40,-30),new(-21,-48),new(-6,-49),
            new(10,-43),new(25,-40),new(40,-29),new(44,-13),new(50,4),
            new(46,18),new(39,26.23f)
        };
        const float ripple=(.43f+.88f)/2;
        for(int i=1;i<points.Length-1;i++)
            points[i]=Vector2.Lerp(47*Unit(points[i]),points[i],ripple*strength);

        var curve=new PointF[1+3*(points.Length-1)+6];
        int n=0;
        curve[n++]=P(points[0]);
        var tangent=Unit(points[1]-new Vector2(33,32));
        for(int i=1;i<points.Length;i++)
        {
            var a=points[i-1];var b=points[i];
            var next=i+1<points.Length?points[i+1]:new Vector2(27,38);
            float handle=.343f*Vector2.Distance(a,b);
            curve[n++]=P(a+handle*tangent);
            tangent=Unit(next-a);
            curve[n++]=P(b-handle*tangent);
            curve[n++]=P(b);
        }
        // Replace the last circular arc with a rounded lobe. There is no
        // interior seam or separate drop, even at low slider values.
        PointF Lobe(Vector2 arc,Vector2 full)=>P(Vector2.Lerp(arc,full,strength));
        curve[n++]=Lobe(new(36.46f,30),new(51.3f,32.3f));
        curve[n++]=Lobe(new(33.45f,33.4f),new(49.2f,49.4f));
        curve[n++]=Lobe(new(29.93f,36.25f),new(36.4f,53.3f));
        curve[n++]=Lobe(new(26.42f,39.14f),new(28,55.8f));
        curve[n++]=Lobe(new(22.59f,41.52f),new(20.9f,50.9f));
        curve[n]=curve[0];
        return curve;
    }
}
