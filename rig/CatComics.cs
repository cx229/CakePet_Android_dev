using System.Drawing;
using System.Numerics;
using CakePet.Core;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // Draw through the existing fur, stripe, bandage and tail ornament paths.
    // The tip follows the midsection by up to 85 ms, including on rebound.
    private void SideTail(float length)
    {
        if(pose.Comic is not {} cue||pose.SideCurl<=0)return;
        // The renderer mirrors the entire animal. Stay in rig space, with
        // joint 23 fixed on the haunch even for an authored cross-body tap.
        var root=bones[23].Translation;
        var last=root;
        var target=new Vector3(root,0);
        float room=cue.Side<0?root.X-76:924-root.X;
        float segment=Math.Min(57*(.65f+.35f*length),Math.Max(12,room/6));
        float t=pose.ComicTime%3200;
        static float Tap(float t,float start)
        {
            float u=(t-start)/335;
            if(u<0||u>=1.33f)return 0;
            if(u>1)return .105f*MathF.Sin((u-1)*MathF.PI/.33f);
            return MathF.Sin(MathF.PI*.5f*Math.Min(u/.67f,(1-u)/.33f));
        }
        for(int j=1;j<=6;j++)
        {
            float age=t-85*(j-1)/5f;
            float bend=cue.Tail switch
            {
                "tap"=>.43f*Tap(age,790)+.32f*Tap(age,1530)+.41f*Tap(age,1950),
                "lash"=>.45f+.38f*MathF.Sin(.018f*age),
                "shake"=>.31f+.074f*MathF.Sin(.051f*age),
                _=>.51f+.046f*MathF.Sin(age*.006f)
            };
            // Rotate each link through depth. The wave reaches the tip last,
            // so the links never all point straight at the camera together.
            var step=bones[23+j].Translation-last;
            last=bones[23+j].Translation;
            float phase=Math.Clamp((pose.SideCurl-.05f*(j-1))/.75f,0,1);
            float u=phase*phase*(3-2*phase);
            float arc=MathF.Sin(MathF.PI*u);
            float angle=(29-9*(j-1)-bend*(12+10*(j-1)))*MathF.PI/180;
            float radius=step.Length()+(segment-step.Length())*u;
            float dy=step.Y*(1-u)+segment*MathF.Sin(angle)*u;
            // Lift the free end over the toes and keep the proximal arc low.
            // At quarter-turn the projected horizontal span vanishes. Keep
            // a vertical tangent here so the ribbon cannot fold through itself.
            float lift=j switch {1=>.22f,2=>.84f,3=>.87f,_=>1.2f-.11f*j};
            dy-=radius*arc*lift;
            dy=Math.Clamp(Math.Clamp(target.Y+dy,60,940)-target.Y,-radius,radius);
            float horizontal=MathF.Sqrt(Math.Max(0,radius*radius-dy*dy));
            float start=step.X<0?MathF.PI:0;
            float yaw=start+((cue.Side<0?MathF.PI:0)-start)*u;
            float dx=Math.Clamp(horizontal*MathF.Cos(yaw),60-target.X,940-target.X);
            target+=new Vector3(dx,dy,MathF.Sqrt(Math.Max(0,horizontal*horizontal-dx*dx)));
            // Oblique projection: a link moving toward the viewer rises in
            // the image. All layers and the tip mount use the same projection.
            bones[23+j].Translation=new(target.X,target.Y-.08f*target.Z);
        }
    }

    private void Comics(CatPose original,float scale,int facing,float drop)
    {
        if(!pose.HasBody||original.Comic is not {} cue||original.ComicTime<cue.Delay)return;
        // Use screen space so a mirrored pet never reverses lettering.
        var state=g.Save();
        g.ResetTransform();g.ScaleTransform(scale,scale);
        PointF Screen(int i)
        {
            var p=At(i);
            if(pose.Comic?.Gesture=="boxNap")
            {
                var (x,y,size)=CartonPlacement();
                p=new PointF(x+p.X*size,y+p.Y*size);
            }
            return new(facing<0?1000-p.X:p.X,p.Y+drop);
        }
        var head=Screen(5);var lip=Screen(10);
        int side=cue.Position!=0?cue.Position:head.X>=500?-1:1;
        float ms=(original.ComicTime-cue.Delay)%60000;
        float tick=ms*.001f;
        var ink=Color.FromArgb(47,40,52);
        var scarlet=Color.FromArgb(234,75,67);
        using var paper=Stroke(Paper,23);
        using var dark=Stroke(ink,12);
        using var red=Stroke(scarlet,12);
        using var fill=new SolidBrush(Paper);
        using var mark=new SolidBrush(ink);
        bool sleepFX=CatPose.RestPreview(cue.Gesture)==0||original.Asleep||cue.Gesture is "doze" or "startle" or "yawn";
        if(cue.Zzz&&sleepFX)
        {
            int direction=cue.Bubble!=""?-side:side;
            for(int i=0;i<3;i++)
            {
                float f=(tick* .28f+i*.17f)%1;
                if(f>.74f)continue;
                int alpha=(int)(255*Math.Clamp(Math.Min(f,.74f-f)*7,0,1));
                float z=13+23*f;
                float x=Math.Clamp(head.X+direction*(196+120*f+14*MathF.Sin(f*12)),55,945);
                // Keep the sleeping marks above the raised back in a curl.
                float y=Math.Clamp(head.Y-(pose.CurledUp?285:pose.RestStyle=="loaf"?177:138)-301*f,55,922);
                PointF[] stroke=[new(x-z,y-z*.75f),new(x+z*.73f,y-1.2f*z),new(x-z*.63f,y+z*1.26f),new(x+z,y+.82f*z)];
                using var halo=Stroke(Color.FromArgb(alpha,Paper),22);
                using var letter=Stroke(Color.FromArgb(alpha,75,91,151),12);
                g.DrawLines(halo,stroke);g.DrawLines(letter,stroke);
            }
        }
        if(cue.Puff&&sleepFX&&(!pose.IsProneNap||pose.Blink>.96f))
        {
            float f=tick%3.54f/3.54f;
            float r=10+52*MathF.Sin(f*MathF.PI);
            var c=Offset(lip,side*(r+4),-r*.4f);
            if(pose.IsProneNap)
            {
                // Keep the sleeping bubble below the lids. Grow and deflate
                // only while asleep, including long loops and custom delays.
                float amplitude=Math.Clamp((pose.Blink-.95f)*20,0,1)*Math.Clamp((pose.RestAmount-.78f)/.22f,0,1);
                r=(17-11*pose.Breath)*amplitude;
                c=Offset(lip,(cue.Position==0?facing:side)*(r+2),-r*.27f);
            }
            c.Y=Math.Min(987-r,c.Y);
            using var rim=Stroke(Color.FromArgb(213,81,119,158),6);
            using var soap=new SolidBrush(Color.FromArgb(171,192,232,255));
            g.FillEllipse(soap,Box(c,r,r));g.DrawEllipse(rim,Box(c,r,r));
            g.FillEllipse(fill,Box(Offset(c,-.32f*r,-.35f*r),r*.19f,r*.22f));
        }
        if(cue.Sigh)
        {
            float f=tick%3.3f/2;
            if(f<1)
            {
                int dir=cue.Bubble!=""?-side:side;
                var c=Offset(lip,dir*(154+154*f),-30-80*f);
                int a=(int)(252*MathF.Sin(f*MathF.PI));
                using var cloud=new SolidBrush(Color.FromArgb(a,Paper));
                using var rim=Stroke(Color.FromArgb(a,112,124,149),6);
                PointF Q(float x,float y)=>Offset(c,x*dir,y);
                using var sigh=new GraphicsPath();
                sigh.AddBezier(Q(-68,9),Q(-8,-2),Q(-43,-48),Q(-8,-40));
                sigh.AddBezier(Q(-8,-40),Q(22,-78),Q(68,-45),Q(50,-20));
                sigh.AddBezier(Q(50,-20),Q(87,6),Q(45,49),Q(15,24));
                sigh.AddBezier(Q(15,24),Q(-14,45),Q(-27,10),Q(-68,9));
                g.FillPath(cloud,sigh);g.DrawPath(rim,sigh);
            }
        }
        if(cue.Waves&&(cue.Gesture!="scream"||original.Cry>.08f))
        {
            for(int i=0;i<3;i++)
            {
                float f=(tick*1.85f+i/3f)%1;
                float radius=92+f*184;
                int alpha=(int)(255*MathF.Sin(f*MathF.PI));
                using var outer=Stroke(Color.FromArgb(alpha,Paper),24-8*f);
                using var inner=Stroke(Color.FromArgb(alpha,scarlet),13-7*f);
                foreach(var pen in new[]{outer,inner})
                foreach(float start in new[]{-19f,161f})
                    g.DrawArc(pen,Box(lip,radius,.83f*radius),start,38);
            }
        }
        if(cue.Smoke)
        {
            for(int i=0;i<4;i++)
            {
                float f=(tick*1.2f+i*.25f)%1;
                var c=Offset(head,(i%2==0?-1:1)*(195+f*92),-100-175*f);
                var bounds=Box(c,15+23*f,14+24*f);
                using var puff=new SolidBrush(Color.FromArgb((int)(205*(1-f)),Paper));
                using var rim=Stroke(Color.FromArgb((int)(160*(1-f)),ink),6);
                g.FillEllipse(puff,bounds);g.DrawEllipse(rim,bounds);
            }
        }
        if(cue.Anger)
        {
            var c=new PointF(Math.Clamp(head.X-side*174,78,922),Math.Clamp(head.Y-140+6*MathF.Sin(tick*15),80,909));
            float r=47+7*MathF.Sin(tick*11);
            foreach(var pen in new[]{paper,red})
            foreach(int sx in new[]{-1,1})foreach(int sy in new[]{-1,1})
                g.DrawBezier(pen,Offset(c,sx*12,sy*r),Offset(c,sx*14,sy*15),Offset(c,sx*15,sy*14),Offset(c,sx*r,sy*12));
        }
        if(cue.Sweat)
        {
            float f=tick%1;
            var c=new PointF(Math.Clamp(head.X-side*201,44,956),Math.Clamp(head.Y-85+f*f*78,85,935));
            using var water=new SolidBrush(Color.FromArgb(109,197,243));
            using var path=new GraphicsPath();
            path.AddBezier(Offset(c,0,-58),Offset(c,12,-32),Offset(c,55,22),Offset(c,0,30));
            path.AddBezier(Offset(c,0,30),Offset(c,-55,22),Offset(c,-12,-32),Offset(c,0,-58));
            g.FillPath(water,path);g.DrawPath(dark,path);
        }
        if(cue.Bubble!="")
        {
            float w=cue.Bubble switch{"text"=>Math.Clamp(76+53*cue.Text.Length,230,424),"dots"=>Math.Max(210,76+38*cue.Dots),_=>260};
            float h=cue.Bubble=="text"&&cue.Text.Length>6?176:144;
            float x=Math.Clamp(head.X+side*268,w/2+35,965-w/2);
            float y=Math.Clamp(head.Y-332+8*MathF.Sin(tick*4),h/2+36,899-h/2);
            g.TranslateTransform(x,y);
            float pop=Math.Min(1,ms/190);
            float zoom=.5f+.5f*pop+.19f*MathF.Sin(pop*MathF.PI);
            g.ScaleTransform(zoom,zoom);
            using var path=new GraphicsPath();
            float a=w/2,b=h/2;
            if(cue.Frame=="burst")
            {
                var points=new PointF[32];
                for(int j=0;j<32;j++)
                {
                    float r=j%2==0?1.17f:.91f,angle=j*MathF.PI/16;
                    points[j]=new PointF(r*a*MathF.Cos(angle),r*b*MathF.Sin(angle));
                }
                path.AddPolygon(points);
            }
            else if(cue.Frame=="cloud")
            {
                for(int i=0;i<10;i++)
                {
                    PointF Edge(float n,float r)=>new(a*r*MathF.Cos(n*MathF.Tau/10),b*r*MathF.Sin(n*MathF.Tau/10));
                    path.AddBezier(Edge(i,.96f),Edge(i+.15f,1.24f),Edge(i+.85f,1.24f),Edge(i+1,.96f));
                }
                path.CloseFigure();
                foreach(int j in new[]{1,2})
                {
                    var disk=Box(new PointF(-side*(32+j*27),b+8+23*j),21-5*j,21-5*j);
                    g.FillEllipse(fill,disk);g.DrawEllipse(dark,disk);
                }
            }
            else if(cue.Frame!="none")
            {
                path.AddArc(-a,-b,h,h,90,180);
                path.AddArc(a-h,-b,h,h,270,180);
                float start=-side*24;
                path.AddLine(start+22,b,start-side*45,b+40);
                path.AddLine(start-side*45,b+40,start-22,b);path.CloseFigure();
            }
            if(path.PointCount>0){g.FillPath(fill,path);g.DrawPath(dark,path);}
            if(cue.Bubble=="dots")
            {
                int count=Math.Min(cue.Dots,1+(int)(ms/235)%(cue.Dots+4));
                for(int j=0;j<count;j++)
                {
                    var pt=new PointF((j-(cue.Dots-1)*.5f)*37,4);
                    g.FillEllipse(fill,Box(pt,15,15));g.FillEllipse(mark,Box(pt,11,11));
                }
            }
            else if(cue.Bubble=="scribble")
            {
                var points=new PointF[56];
                for(int j=0;j<points.Length;j++)
                {
                    float k=j*.39f+tick*2.4f;
                    points[j]=new(71*MathF.Sin(k)+20*MathF.Sin(1.63f*k+tick),34*MathF.Cos(1.38f*k)+11*MathF.Cos(2.3f*k));
                }
                if(cue.Frame=="none")g.DrawCurve(paper,points);
                using var scribble=Stroke(ink,9);
                g.DrawCurve(scribble,points);
            }
            else if(cue.Bubble=="heart")
            {
                using var heart=new GraphicsPath();
                heart.AddBezier(0,45,-93,-12,-33,-70,0,-25);
                heart.AddBezier(0,-25,33,-70,93,-12,0,45);
                using var blush=new SolidBrush(scarlet);
                g.FillPath(blush,heart);g.DrawPath(dark,heart);
            }
            else if(cue.Bubble!="empty")
            {
                string label=cue.Bubble switch{"question"=>"？","alert"=>"！",_=>cue.Text};
                float size=cue.Bubble=="text"?Math.Min(55,(w-50)/Math.Max(2,label.Length)):76;
                g.Text(label,0,0,size,ink,cue.Frame=="none"?Paper:null,0);

            }
        }
        g.Restore(state);
    }
}
