package otw.music;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import otw.music.Style.Lettering;

/**
 * Soft light and shade for the lyrics in the world. The game's text shader drops every pixel below a tenth of full
 * strength, which would cut a glow off with a hard edge. So these are pictures drawn the way the glowing eyes of a
 * spider are. Shader packs keep those soft as well, unlike the beam of a beacon.
 */
final class Halo {
    private Halo() {}

    /** Room around a word, and the part of it above and below the middle of the line, in font units. */
    static final float PAD=4, TALL=10;
    private static final float SHARP=2.4f;
    private static final int SLOTS=24;
    private static int next;

    /** A blurred copy of every word of a line, side by side in one picture. left and right are parts of its width. */
    record Words(Ui.Picture picture,float[] left,float[] right) {
        boolean ready() { return picture.ready(); }
    }
    record Text(String text,float width) {}

    /** Null when there is no font file to draw the letters with. The names of the pictures go round, so they do not pile up. */
    static Words words(List<Text> texts,Lettering lettering,float baseline) {
        if (lettering==Lettering.DEFAULT || texts.isEmpty()) return null;
        float all=0;
        for (Text one:texts) all+=one.width+2*PAD;
        float sharp=Math.min(SHARP,4000/all);
        int w=Math.max(1,Math.round(all*sharp)), h=Math.round(2*TALL*sharp);
        float[] left=new float[texts.size()], right=new float[texts.size()];
        float at=0;
        for (int i=0;i<left.length;i++) { left[i]=at/all; at+=texts.get(i).width+2*PAD; right[i]=at/all; }
        float size=lettering==Lettering.HAND ? 12 : lettering==Lettering.ITALIC ? 11.6f : 10;
        Font own=Ui.lyricFont(lettering==Lettering.SMOOTH ? "b" : lettering.family).deriveFont(size*sharp), spare=new Font(Font.SANS_SERIF,Font.BOLD,Math.round(9*sharp));
        var picture=new Ui.Picture("glow/"+next++%SLOTS);
        CompletableFuture.supplyAsync(()->{
            var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
            Graphics2D g=image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            var metrics=new FontRenderContext(null,true,true);
            for (int i=0;i<left.length;i++) {
                Text one=texts.get(i);
                if (one.text.isBlank()) continue;
                var shape=new TextLayout(one.text,own.canDisplayUpTo(one.text)<0?own:spare,metrics);
                // The game rounds the places of its letters a little differently.
                double wide=one.width*sharp/Math.max(1,shape.getAdvance());
                g.fill(shape.getOutline(new AffineTransform(wide,0,0,1,left[i]*w+PAD*sharp,(TALL+baseline)*sharp)));
            }
            g.dispose();
            return Ui.blurred(image,Math.max(1,Math.round(sharp*.85f)));
        }).thenAccept(image->picture.fill(image,true));
        return new Words(picture,left,right);
    }

    /**
     * One word of the picture, with the middle of the word at zero.
     * @param x places of the letters from the start of the word, @param a strength of each letter
     */
    static void word(PoseStack pose,SubmitNodeCollector out,Words words,int i,float[] x,float[] a,int rgb,float power,float dx,float dy,float z) {
        if (words==null || !words.ready()) return;
        float most=0;
        for (float one:a) most=Math.max(most,one*power);
        if (most<.01f) return;
        int n=a.length;
        float wide=x[n], all=wide+2*PAD, from=words.left[i], span=words.right[i]-from;
        float[] at=new float[n+2], strength=new float[n+2];
        at[0]=-PAD; strength[0]=a[0];
        for (int c=1;c<n;c++) { at[c]=x[c]; strength[c]=(a[c-1]+a[c])/2; }
        at[n]=wide+PAD; strength[n]=a[n-1];
        out.submitCustomGeometry(pose,RenderTypes.eyes(words.picture.id()),(place,to)->{
            for (int c=0;c<n;c++) quad(place,to,at[c]-wide/2+dx,-TALL+dy,at[c+1]-wide/2+dx,TALL+dy,z,
                from+span*(at[c]+PAD)/all,from+span*(at[c+1]+PAD)/all,Fx.argb(rgb,strength[c]*power),Fx.argb(rgb,strength[c+1]*power));
        });
    }
    /** A round spot, or an oval one. */
    static void spot(PoseStack pose,SubmitNodeCollector out,float x,float y,float z,float w,float h,int argb) {
        if (argb>>>24<3 || !Ui.spot().ready()) return;
        soft(pose,out,Ui.spot().id(),x,y,z,w,h,argb);
    }
    static void soft(PoseStack pose,SubmitNodeCollector out,Identifier id,float x,float y,float z,float w,float h,int argb) {
        out.submitCustomGeometry(pose,RenderTypes.eyes(id),(place,to)->quad(place,to,x-w/2,y-h/2,x+w/2,y+h/2,z,0,1,argb,argb));
    }
    /** Many small spots in one go. x, y, z, size and colour of each. */
    static void sparks(PoseStack pose,SubmitNodeCollector out,float[] spots,int[] colours,int count) {
        if (count==0 || !Ui.spot().ready()) return;
        out.submitCustomGeometry(pose,RenderTypes.eyes(Ui.spot().id()),(place,to)->{
            for (int i=0;i<count;i++) {
                float x=spots[i*4], y=spots[i*4+1], half=spots[i*4+3]/2;
                quad(place,to,x-half,y-half,x+half,y+half,spots[i*4+2],0,1,colours[i],colours[i]);
            }
        });
    }
    /** A sharp picture, such as a cover. */
    static void picture(PoseStack pose,SubmitNodeCollector out,Identifier id,float x,float y,float z,float w,float h,int argb) {
        if (argb>>>24<26) return;
        out.submitCustomGeometry(pose,RenderTypes.text(id),(place,to)->quad(place,to,x-w/2,y-h/2,x+w/2,y+h/2,z,0,1,argb,argb));
    }
    /** A continuous light sweep across a transparent word texture. */
    static void letters(PoseStack pose,SubmitNodeCollector out,Identifier id,float x,float y,float w,float h,
                        float reach,float edge,int rgb,float alpha) {
        float split=Math.clamp(reach-x,0,w);
        float end=Math.min(w,split+edge);
        int lit=Fx.argb(rgb,alpha), dim=Fx.argb(0xEFF4FF,alpha*.70f);
        out.submitCustomGeometry(pose,RenderTypes.text(id),(place,to)->{
            if (split>0) quad(place,to,x,y,x+split,y+h,0,0,split/w,lit,lit);
            if (end>split) quad(place,to,x+split,y,x+end,y+h,0,split/w,end/w,reach>x?lit:dim,dim);
            if (end<w) quad(place,to,x+end,y,x+w,y+h,0,end/w,1,dim,dim);
        });
    }
    /** Seen from both sides. */
    static void quad(PoseStack.Pose place,VertexConsumer to,float x0,float y0,float x1,float y1,float z,float u0,float u1,int left,int right) {
        if ((left>>>24)+(right>>>24)==0) return;
        corner(place,to,x0,y0,z,u0,0,left); corner(place,to,x0,y1,z,u0,1,left); corner(place,to,x1,y1,z,u1,1,right); corner(place,to,x1,y0,z,u1,0,right);
        corner(place,to,x1,y0,z,u1,0,right); corner(place,to,x1,y1,z,u1,1,right); corner(place,to,x0,y1,z,u0,1,left); corner(place,to,x0,y0,z,u0,0,left);
    }
    static void corner(PoseStack.Pose place,VertexConsumer to,float x,float y,float z,float u,float v,int argb) {
        to.addVertex(place,x,y,z).setColor(argb).setUv(u,v).setUv1(0,10).setUv2(240,240).setNormal(0,1,0);
    }
}
