package otw.music;

import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import otw.music.Karaoke.Part;
import otw.music.Style.*;
import otw.music.Ui.Face;

/** A window on the lyrics: the box on the screen, the page in the panel, the music video. Each keeps its own scroll position. */
final class LyricsView {
    /** How the lines look. anchor is where the sung row sits, as a part of the height. */
    record Paint(Face face,int rgb,Effect fx,float power,Align align,Change change,boolean smooth,boolean upper,boolean heavy,boolean letters,
                 boolean previous,boolean progress,boolean countdown,boolean shadow,boolean chorus,float anchor) {
        static Paint page(Face face) {
            return new Paint(face,Ui.TEXT&0xFFFFFF,Effect.NONE,0,Align.LEFT,Change.SCROLL,true,false,false,true,true,false,true,false,false,.34f);
        }
    }
    /** small is the width in the resting face. */
    record Row(String text,Fx.Letters letters,int first,float small) {}
    /** Lines at rest are a little smaller. They have a face of their own, because scaled letters are not sharp. */
    record Block(String text,boolean rest,Face face,Face resting,List<Row> rows,float[] from,float[] span,Sweep sweep,int step,int top,int height) {}
    /** A move of the lines that is under way. Lines further down follow a little later. */
    private record Glide(double start,float seconds,float way,int focus) {
        float left(int block,double now) {
            float behind=Math.clamp(block-focus,0,3)*.06f*seconds;
            return way*(1-Fx.ease((float)(now-start-behind)/seconds));
        }
        boolean over(double now) { return now-start>seconds*1.2; }
    }
    /** Lines drawn in the last frame, for clicks. */
    record Seen(int index,int top,int bottom) {}
    final List<Seen> seen=new ArrayList<>();

    private Object source;
    private Paint style;
    private List<Block> blocks=List.of();
    private int forWidth,active=-2;
    private float offset,focus=1;
    private final List<Glide> glides=new ArrayList<>();
    private int prepared;
    private long lastFrame;

    private void layout(Track track,Paint paint,int width) {
        source=track.lines;
        style=paint;
        forWidth=width;
        active=-2;
        blocks=new ArrayList<>();
        int top=0;
        for (int i=0;i<track.lines.size();i++) {
            Face face=paint.chorus && track.chorus(i) ? new Face(paint.face.family(),paint.face.units()*1.18f) : paint.face;
            Block block=block(track,i,face,width,top,paint.letters,paint.upper);
            blocks.add(block);
            top+=block.height+Math.round(block.step*.42f);
        }
    }
    /** One line in a face, broken into rows of at most this width. */
    static Block block(Track track,int i,Face face,int width,int top,boolean letters,boolean upper) {
        var line=track.lines.get(i);
        int step=rowHeight(face);
        String text=line.text();
        boolean whole=!Ui.separable(text), rest=Track.rest(line);
        List<Part> parts=track.synced && letters && !whole && !rest ? track.parts(i) : List.of();
        if (!parts.isEmpty()) {
            var joined=new StringBuilder();
            for (Part part:parts) joined.append(part.text());
            text=joined.toString();
        }
        float[] from=null, span=null;
        Sweep sweep=null;
        if (!parts.isEmpty()) {
            sweep=new Sweep(line.segments()==null || line.segments().isEmpty() ? parts : whole(line,parts),line.timeMs(),line.segments()!=null && !line.segments().isEmpty());
            int count=text.codePointCount(0,text.length()), at=0;
            from=new float[count];
            span=new float[count];
            for (Part part:parts) {
                int size=part.text().codePointCount(0,part.text().length());
                float each=(part.endMs()-part.timeMs())/(float)(size+1);
                for (int c=0;c<size;c++,at++) { from[at]=part.timeMs()-line.timeMs()+c*each; span[at]=Math.max(1,each); }
            }
        }
        if (upper) {
            String big=text.toUpperCase(Locale.ROOT);
            if (big.codePointCount(0,big.length())==text.codePointCount(0,text.length())) text=big; // ß becomes two letters
        }
        Face resting=new Face(face.family(),face.units()*REST);
        if (face.family().equals("mc") || resting.px()>=face.px()) resting=face;
        int[] cuts=wrap(text,face,width);
        var rows=new ArrayList<Row>();
        for (int r=0;r+1<cuts.length;r++) {
            String shown=text.substring(cuts[r],cuts[r+1]).stripTrailing();
            rows.add(new Row(shown,Fx.Letters.of(shown,!whole,face),text.codePointCount(0,cuts[r]),Ui.width(shown,resting)));
        }
        return new Block(text,rest,face,resting,rows,from,span,sweep,step,top,rows.size()*step);
    }

    private static final float REST=.96f, DIM=.45f, SUNG=.3f;
    /** The parts as they came with the lyrics, when their text is the text of the line. */
    private static List<Part> whole(Karaoke.Line line,List<Part> parts) {
        var given=line.segments();
        for (Part part:given) if (part.endMs()<=part.timeMs()) return parts;
        var joined=new StringBuilder();
        for (Part part:given) joined.append(part.text());
        return joined.toString().equals(line.text()) ? given : parts;
    }
    /** The line that has the reader's attention. It gets it a moment before it is sung, in the pause after the last word. */
    private int front(Track track,int index,long now) {
        int next=index+1;
        if (!track.synced || next>=blocks.size()) return index;
        return now>=track.lines.get(next).timeMs()-lead(track,next) ? next : index;
    }
    private long lead(Track track,int line) {
        if (line<=0 || line>=blocks.size()) return 400;
        Block before=blocks.get(line-1);
        long end=track.lines.get(line-1).timeMs()+(before.sweep==null ? 0 : (long)before.sweep.end());
        return Math.clamp(track.lines.get(line).timeMs()-end,350,500);
    }

    void draw(GuiGraphicsExtractor g,Track track,long nowMs,int x,int y,int w,int h,Paint paint) {
        if (source!=track.lines || forWidth!=w || !paint.equals(style)) layout(track,paint,w);
        seen.clear();
        if (blocks.isEmpty()) return;
        long clock=System.nanoTime();
        double wall=clock/1e9;
        float dt=Math.min(.1f,(clock-lastFrame)/1e9f);
        boolean fresh=active==-2 || clock-lastFrame>500_000_000L, slides=paint.smooth && paint.change==Change.SCROLL;
        lastFrame=clock;
        int sung=track.index(nowMs), index=slides ? front(track,sung,nowMs) : sung;
        boolean changed=index!=active, onward=index==active+1;
        if (changed) { active=index; focus=0; prepared=0; }
        Block current=blocks.get(Math.max(0,index));
        // Long lines follow the row that is being sung.
        float target=current.top+Math.max(0,sungRow(track,current,index,nowMs)-1)*current.step-h*paint.anchor;
        if (paint.previous && index>0 && paint.anchor<.1f) target=Math.min(target,blocks.get(index-1).top);
        glides.removeIf(glide->glide.over(wall));
        if (fresh) { focus=1; glides.clear(); }
        else {
            if (!slides) glides.clear();
            else if (Math.abs(target-offset)>.5f) {
                // From far away the lines come in from close by, instead of flying past.
                float way=Math.clamp(target-offset,-h*.8f,h*.8f);
                if (way!=target-offset) glides.clear();
                glides.add(new Glide(wall,changed && onward ? Math.max(.35f,lead(track,index)/1000f) : .45f,way,index));
            }
            focus=Math.min(1,focus+dt*(paint.change==Change.SCROLL?2.5f:3.6f));
        }
        offset=target;
        float turn=Fx.ease(focus), appear=paint.change==Change.SCROLL ? 1 : Fx.smooth(focus*1.4f);
        double time=wall%100000;
        prepare(index+1);
        g.enableScissor(x-w/6,y,x+w+w/6,y+h);
        try {
            for (int i=0;i<blocks.size();i++) {
                Block block=blocks.get(i);
                float exact=y+block.top-offset;
                for (Glide glide:glides) exact+=glide.left(i,wall);
                int top=(int)Math.floor(exact+.001f);
                if (top+block.height<y || top>y+h) continue;
                if (i<index && !paint.previous && (!slides || i<index-1 || focus>.6f)) continue;
                seen.add(new Seen(i,Math.max(y,top),Math.min(y+h,top+block.height)));
                boolean now=i==index, leaving=i==index-1 && focus<1 && slides;
                int away=Math.abs(i-index);
                float rest=i<index ? Math.max(.26f,SUNG+.02f-.02f*away) : Math.max(.24f,.46f-.06f*away);
                float strength=now ? DIM+(1-DIM)*turn : leaving && track.synced ? 1+(rest-1)*turn : rest;
                if (i==index-1 && !paint.previous) strength*=1-focus/.6f;
                strength*=now ? 1 : appear;
                if (paint.shadow && !now) strength=Math.max(strength,Math.min(strength*1.35f,.72f)); // no panel behind the words
                g.pose().pushMatrix();
                if (!glides.isEmpty()) g.pose().translate(0,exact-top);
                try {
                    if (block.rest) {
                        if (now && paint.countdown && track.synced) rest(g,track,index,nowMs,x,top,w,block,paint,strength);
                        else if (!(leaving && paint.countdown)) line(g,block,0,x,y,w,h,top,strength*(paint.countdown&&i<index?.5f:1),paint);
                        continue;
                    }
                    boolean words=block.sweep!=null && paint.fx==Effect.NONE && !paint.heavy;
                    long into=nowMs-track.lines.get(i).timeMs();
                    for (int r=0;r<block.rows.size();r++) {
                        if (words && (now || leaving)) words(g,block,r,into,x,y,w,h,top,now?turn:1-turn,now?1:strength,now?.4f+(DIM-.4f)*turn:DIM+(rest-DIM)*turn,paint);
                        else if (now) sung(g,track,block,r,into,x,y,w,h,top,strength,paint,time);
                        else line(g,block,r,x,y,w,h,top,strength,paint);
                    }
                } finally { g.pose().popMatrix(); }
                if (now && paint.progress && track.synced) progress(g,track,index,nowMs,x,top,w,block,paint);
            }
        } finally { g.disableScissor(); }
    }
    /** One word per frame, so a new line never costs a visible pause. */
    private void prepare(int line) {
        // Both faces of the line now and of the next one, for when they change places.
        if (prepared==0) for (int i=Math.max(0,line-1);i<=Math.min(line,blocks.size()-1);i++) for (Row row:blocks.get(i).rows) {
            Ui.prepare(row.text,blocks.get(i).face,0);
            Ui.prepare(row.text,blocks.get(i).resting,0);
        }
        if (line<0 || line>=blocks.size()) return;
        Block block=blocks.get(line);
        if (block.sweep==null || style.fx!=Effect.NONE || style.heavy || prepared<0) return;
        boolean more=false;
        for (Row row:block.rows) more|=block.sweep.prepare(row.text,row.first,row.letters.x(),block.face,prepared);
        prepared=more ? prepared+1 : -1;
    }
    /** size: 0 at rest, 1 for the line being sung. */
    private static void words(GuiGraphicsExtractor g,Block block,int r,long into,int x,int y,int w,int h,int top,float size,float lit,float dim,Paint paint) {
        Row row=block.rows.get(r);
        int rowTop=top+r*block.step, baseline=Ui.middle(rowTop+block.step/2,block.face), left=left(row,x,w,paint.align);
        float a=shade(rowTop,y,h,block.step), small=block.resting.px()/(float)block.face.px(), scale=small+(1-small)*size;
        var pose=g.pose();
        pose.pushMatrix();
        if (scale<1) {
            float px=paint.align==Align.RIGHT ? x+w : paint.align==Align.CENTER ? x+w/2f : x, py=rowTop+block.step/2f;
            pose.translate(px,py);
            pose.scale(scale,scale);
            pose.translate(-px,-py);
        }
        block.sweep.draw(g,row.text,row.letters.x(),row.first,left,baseline,block.face,paint.rgb,lit*a,dim*a,into,paint.shadow);
        pose.popMatrix();
    }

    private static int left(Row row,int x,int w,Align align) {
        float free=w-row.letters.width();
        return x+Math.round(align==Align.RIGHT ? free : align==Align.CENTER ? free/2 : 0);
    }
    /** Rows fade out near the ends of the window instead of being cut. */
    private static float shade(int rowTop,int y,int h,int step) {
        return Math.clamp(Math.min(1+(rowTop-y)/(step*.7f),(y+h-rowTop-step*.15f)/(step*.85f)),0f,1f);
    }
    private static void line(GuiGraphicsExtractor g,Block block,int r,int x,int y,int w,int h,int top,float strength,Paint paint) {
        Row row=block.rows.get(r);
        Face face=block.resting;
        int rowTop=top+r*block.step, baseline=Ui.middle(rowTop+block.step/2,face);
        int left=x+Math.round(paint.align==Align.RIGHT ? w-row.small : paint.align==Align.CENTER ? (w-row.small)/2 : 0);
        float a=strength*shade(rowTop,y,h,block.step);
        if (paint.shadow) Ui.text(g,row.text,left+Ui.hair(face),baseline+Ui.hair(face),face,Ui.alpha(0xFF000000,a*.7f));
        Ui.text(g,row.text,left,baseline,face,Ui.alpha(Ui.TEXT,a));
    }

    private void sung(GuiGraphicsExtractor g,Track track,Block block,int r,long into,int x,int y,int w,int h,int top,float strength,Paint paint,double time) {
        Row row=block.rows.get(r);
        int rowTop=top+r*block.step, baseline=Ui.middle(rowTop+block.step/2,block.face), left=left(row,x,w,paint.align);
        float a=shade(rowTop,y,h,block.step)*(paint.change==Change.SCROLL?1:Fx.smooth(focus*1.6f));
        float[] lit=null;
        if (block.from!=null) {
            lit=new float[row.letters.count()];
            for (int i=0;i<lit.length;i++) {
                int at=Math.min(block.from.length-1,row.first+i);
                lit[i]=.42f+.58f*Math.clamp((into-block.from[at])/block.span[at],0f,1f);
            }
        } else a*=strength;
        var pose=g.pose();
        pose.pushMatrix();
        if (paint.change==Change.POP && focus<1) {
            float t=focus, grow=t<.55f ? .8f+.27f*Fx.smooth(t/.55f) : 1.07f-.07f*Fx.smooth((t-.55f)/.45f);
            float cx=left+row.letters.width()/2, cy=rowTop+block.step/2f;
            pose.translate(cx,cy);
            pose.scale(grow,grow);
            pose.translate(-cx,-cy);
        }
        Fx.Pen pen=new ScreenPen(g,left,baseline,block.face);
        int color=Fx.argb(paint.rgb,a);
        Fx.draw(paint.fx,paint.power,color,row.letters,lit,block.face.px(),time,pen,paint.shadow);
        if (paint.heavy) Fx.draw(paint.fx==Effect.NONE?Effect.NONE:Effect.DEPTH,0,color,row.letters,lit,block.face.px(),time,
            new ScreenPen(g,left+Ui.hair(block.face),baseline,block.face),false);
        pose.popMatrix();
    }
    record ScreenPen(GuiGraphicsExtractor g,int left,int baseline,Face face) implements Fx.Pen {
        public void glyph(String text,float x,float y,float z,int argb) { Ui.text(g,text,left+x,Math.round(baseline+y),face,argb); }
        /** Cut out of the whole line. A new picture for every step of the singing would come too late. */
        public void part(Fx.Letters line,int from,int to,float x,float y,float z,int argb) {
            if (!Ui.divisible(line.all(),face)) { glyph(line.join(from,to),x,y,z,argb); return; }
            float start=line.x()[from];
            Ui.text(g,line.all(),left+x-start,Math.round(baseline+y),face,argb,start,to==line.count()?Float.MAX_VALUE:line.x()[to]);
        }
        public void spark(float x,float y,float z,float size,int argb) {
            int cx=Math.round(left+x), cy=Math.round(baseline+y), r=Math.max(1,Math.round(size/2)), t=Math.max(1,Math.round(size/9));
            int ink=Ui.alpha(argb,Ui.fade);
            g.fill(cx-r,cy-t/2,cx+r+1,cy-t/2+t,ink);
            g.fill(cx-t/2,cy-r,cx-t/2+t,cy+r+1,ink);
        }
    }

    /** Three dots that light up one after the other, breathe with every one, and burst just before the singing. */
    private static void rest(GuiGraphicsExtractor g,Track track,int index,long now,int x,int top,int w,Block block,Paint paint,float strength) {
        float into=(now-track.lines.get(index).timeMs())/1000f, all=Math.max(.001f,(track.until(index)-track.lines.get(index).timeMs())/1000f);
        float leave=Math.max(.6f,all-.8f), beat=leave/3, gone=Math.clamp((into-leave)/Math.min(.35f,Math.max(.05f,all-leave)),0f,1f);
        float enter=Fx.ease((into+.4f)/.62f), size=gone<=0 ? .76f+.24f*enter : gone<.35f ? 1+.35f*Fx.smooth(gone/.35f) : 1.35f*(1-Fx.smooth((gone-.35f)/.65f));
        float shown=gone<=0 ? enter : gone<.35f ? 1 : 1-Fx.smooth((gone-.35f)/.65f);
        if (into>0 && into<leave) size*=1-.1f*(1-(float)Math.cos(2*Math.PI*(into%beat)/beat));
        float px=block.face.px(), dot=px*.4f, step=dot*1.45f, mid=top+block.step/2f;
        long rest=track.until(index)-now;
        String left=rest>=3000 && into>=0 ? Long.toString((rest+999)/1000) : "";
        float wide=dot+2*step, extra=dot*.8f+Ui.width("00",Ui.SMALL), start=x+(paint.align==Align.RIGHT ? w-wide-extra : paint.align==Align.CENTER ? (w-wide)/2 : 0);
        for (int i=0;i<3;i++) {
            float light=Fx.smooth((into-i*beat)/beat);
            Ui.disc(g,start+wide/2+(i-1)*step*size,mid,dot*size,Fx.argb(paint.rgb,(.25f+.75f*light)*shown));
        }
        if (!left.isEmpty()) Ui.live(g,left,start+wide+dot*.8f,Ui.middle(Math.round(mid),Ui.SMALL),Ui.SMALL,Ui.alpha(Ui.TEXT,.6f*strength*shown));
    }
    private static void progress(GuiGraphicsExtractor g,Track track,int index,long now,int x,int top,int w,Block block,Paint paint) {
        Row last=block.rows.getLast();
        long from=track.lines.get(index).timeMs();
        float part=Math.clamp((now-from)/(float)Math.max(1,track.until(index)-from),0f,1f);
        int thick=Math.max(1,Ui.dp(1.6f)), left=left(last,x,w,paint.align), wide=Math.round(last.letters.width()), at=top+block.height-thick;
        g.fill(left,at,left+wide,at+thick,Ui.alpha(0x40FFFFFF,Ui.fade));
        g.fill(left,at,left+Math.round(wide*part),at+thick,Ui.alpha(0xFF000000|paint.rgb,Ui.fade));
    }

    private static int sungRow(Track track,Block block,int index,long now) {
        if (block.from==null || index<0) return 0;
        long into=now-track.lines.get(index).timeMs();
        int row=0;
        for (int r=1;r<block.rows.size();r++) if (block.from[Math.min(block.from.length-1,block.rows.get(r).first)]<=into) row=r;
        return row;
    }
    static int rowHeight(Face face) { return Math.round(face.px()*1.36f); }

    /** Row i spans characters result[i]..result[i+1]. */
    static int[] wrap(String text,Face face,int width) {
        var rows=new ArrayList<Integer>(List.of(0));
        float[] x=Ui.width(text,face)>width ? Ui.places(text,face) : null;
        for (int start=0,first=0;start<text.length();) {
            int end=text.length(), last=first;
            if (x!=null && x[x.length-1]-x[first]>width) {
                int fits=start, space=-1, spaceAt=first;
                for (int i=start,at=first;i<text.length();at++) {
                    int next=text.offsetByCodePoints(i,1);
                    boolean blank=text.charAt(i)==' '; // may stick out
                    if (!blank && x[at+1]-x[first]>width) break;
                    fits=next; last=at+1;
                    if (blank) { space=next; spaceAt=at+1; }
                    i=next;
                }
                if (space>start) { end=space; last=spaceAt; }
                else if (fits>start) end=fits;
                else { end=text.offsetByCodePoints(start,1); last=first+1; }
            }
            rows.add(end);
            start=end; first=last;
        }
        if (rows.size()==1) rows.add(text.length());
        return rows.stream().mapToInt(Integer::intValue).toArray();
    }
}
