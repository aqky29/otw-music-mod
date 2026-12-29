package otw.music;

import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import otw.music.Overlay.Box;
import otw.music.Style.Placement;
import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
import static otw.music.Ui.*;

/** Moves and sizes the parts of the HUD where they are seen: drag to move, scroll to resize. */
final class HudEditor extends Screen {
    private final Music music;
    private final Screen back;
    private final Track sample=Track.sample();
    private final Style before;
    private String held;
    private double grabX,grabY;
    private int mx,my;
    private boolean snapX,snapY;
    private Box reset,done,split;

    HudEditor(Music music,Screen back) {
        super(Component.literal("Atur posisi"));
        this.music=music;
        this.back=back;
        before=music.lyricsHud.looks.style.copy();
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { Minecraft.getInstance().gui.setScreen(back); }
    @Override public void removed() { music.lyricsHud.looks.poll(true); super.removed(); }

    // The world stays sharp behind the parts. Both game versions have their own form of these methods.
    public void extractBackground(GuiGraphicsExtractor g,int a,int b,float tick) {}
    public void extractBackground(GuiGraphicsExtractor g) {}
    public void extractRenderState(GuiGraphicsExtractor g,int a,int b,float tick) { show(g,a,b); }
    public void extractRenderState(GuiGraphicsExtractor g) {
        try { show(g,(int)g.getClass().getMethod("mouseX").invoke(g),(int)g.getClass().getMethod("mouseY").invoke(g)); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private Style style() { return music.lyricsHud.looks.style; }
    private Overlay overlay() { return music.lyricsHud.overlay; }

    private void show(GuiGraphicsExtractor g,int a,int b) {
        begin(g);
        try {
            mx=a*gui+gui/2; my=b*gui+gui/2;
            g.fill(0,0,Ui.width,Ui.height,0x40070809);
            if (held!=null) {
                int guide=Math.max(1,dp(1));
                if (snapX) g.fill(Ui.width/2-guide/2,0,Ui.width/2-guide/2+guide,Ui.height,0x807BE3C4);
                if (snapY) g.fill(0,Ui.height/2-guide/2,Ui.width,Ui.height/2-guide/2+guide,0x807BE3C4);
            }
            Track playing=music.lyricsHud.playing();
            overlay().draw(g,playing!=null && !playing.lines.isEmpty() ? playing : sample,style(),true);
            for (Map.Entry<String,Box> entry:overlay().boxes.entrySet()) {
                Box box=entry.getValue();
                boolean active=entry.getKey().equals(held) || held==null && entry.getKey().equals(under(mx,my));
                int out=dp(4);
                frame(g,box.x()-out,box.y()-out,box.w()+2*out,box.h()+2*out,dp(16),Math.max(1,dp(1.5f)),active?ACCENT:0x70FFFFFF);
                if (active) tag(g,entry.getKey(),box);
            }
            menu(g);
        } finally { end(g); }
    }
    private void tag(GuiGraphicsExtractor g,String name,Box box) {
        String text=name+size(name);
        int w=Math.round(Ui.width(text,SMALL))+dp(20), h=dp(24), x=Math.clamp(box.x(),0,Math.max(0,Ui.width-w));
        int y=box.y()-h-dp(10)<0 ? box.y()+box.h()+dp(10) : box.y()-h-dp(10);
        rect(g,x,y,w,h,h/2,ACCENT);
        Ui.live(g,text,x+dp(10),middle(y+h/2,SMALL),SMALL,INK);
    }
    private String size(String name) {
        return switch (name) {
            case Overlay.CARD -> " · "+style().cardScale+"%";
            case Overlay.LYRICS -> " · "+style().lyricsScale+"%";
            default -> "";
        };
    }
    private void menu(GuiGraphicsExtractor g) {
        boolean joined=style().lyricsPlacement==Placement.BELOW_CARD;
        String hint="Geser untuk memindahkan, scroll untuk ukuran", apart=joined?"Pisahkan lirik":"Satukan lirik";
        int h=dp(52), gap=dp(8), pad=dp(9);
        int[] wide={Math.round(Ui.width(hint,BODY)),wide(apart),wide("Kembalikan"),wide("Selesai")};
        int w=dp(20)+wide[0]+dp(18)+wide[1]+gap+wide[2]+gap+wide[3]+pad;
        boolean brief=w>Ui.width-dp(24);
        if (brief) w-=wide[0]+dp(18)+dp(20)-pad;
        int x=(Ui.width-w)/2, y=Ui.height*62/100, at=x+(brief?pad:dp(20)), mid=y+h/2;
        rect(g,x,y,w,h,h/2,BG);
        if (!brief) { text(g,hint,at,middle(mid,BODY),BODY,SUB); at+=wide[0]+dp(18); }
        split=button(g,apart,at,mid,wide[1],false); at+=wide[1]+gap;
        reset=button(g,"Kembalikan",at,mid,wide[2],false); at+=wide[2]+gap;
        done=button(g,"Selesai",at,mid,wide[3],true);
    }
    private static int wide(String text) { return Math.round(Ui.width(text,BODY))+dp(30); }
    private Box button(GuiGraphicsExtractor g,String text,int x,int mid,int w,boolean primary) {
        var box=new Box(x,mid-dp(17),w,dp(34));
        boolean hover=box.contains(mx,my);
        rect(g,x,box.y(),w,box.h(),box.h()/2,primary ? hover?0xFFFFFFFF:TEXT : hover?0xFF2D3036:HOVER);
        centred(g,text,x,mid,w,BODY,primary?INK:TEXT);
        return box;
    }
    private String under(double x,double y) {
        String found=null;
        for (var entry:overlay().boxes.entrySet()) if (entry.getValue().contains(x,y)) found=entry.getKey(); // the last one is on top
        return found;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event,boolean twice) {
        if (event.button()!=MOUSE_BUTTON_LEFT || done==null) return true;
        double px=event.x()*gui, py=event.y()*gui;
        Style style=style();
        if (done.contains(px,py)) { onClose(); return true; }
        if (reset.contains(px,py)) {
            Style old=before;
            style.cardX=old.cardX; style.cardY=old.cardY; style.cardScale=old.cardScale; style.lyricsX=old.lyricsX; style.lyricsY=old.lyricsY;
            style.lyricsScale=old.lyricsScale; style.lyricsPlacement=old.lyricsPlacement; style.toastX=old.toastX; style.toastY=old.toastY;
            style.infoX=old.infoX; style.infoY=old.infoY;
            return true;
        }
        if (split.contains(px,py)) {
            style.lyricsPlacement=style.lyricsPlacement==Placement.BELOW_CARD ? Placement.CUSTOM : Placement.BELOW_CARD;
            return true;
        }
        held=under(px,py);
        if (held!=null) {
            Box box=overlay().boxes.get(held);
            grabX=px-box.x(); grabY=py-box.y();
        }
        return true;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy) {
        Box box=held==null ? null : overlay().boxes.get(held);
        if (box==null) return true;
        int x=(int)Math.round(event.x()*gui-grabX), y=(int)Math.round(event.y()*gui-grabY), near=dp(8);
        snapX=Math.abs(x+box.w()/2-Ui.width/2)<near;
        snapY=Math.abs(y+box.h()/2-Ui.height/2)<near;
        float px=snapX ? .5f : Overlay.part(x,box.w(),Ui.width), py=snapY ? .5f : Overlay.part(y,box.h(),Ui.height);
        // The edges catch the part, so a corner is easy to hit.
        px=edge(px,near/(float)Math.max(1,Ui.width-box.w())); py=edge(py,near/(float)Math.max(1,Ui.height-box.h()));
        Style style=style();
        switch (held) {
            case Overlay.CARD -> { style.cardX=px; style.cardY=py; }
            case Overlay.LYRICS -> { style.lyricsPlacement=Placement.CUSTOM; style.lyricsX=px; style.lyricsY=py; }
            case Overlay.TOAST -> { style.toastX=px; style.toastY=py; }
            default -> { style.infoX=px; style.infoY=py; }
        }
        return true;
    }
    private static float edge(float part,float near) { return part<near ? 0 : part>1-near ? 1 : part; }
    @Override public boolean mouseReleased(MouseButtonEvent event) { held=null; snapX=snapY=false; return true; }
    @Override public boolean mouseScrolled(double a,double b,double dx,double dy) {
        String name=under(a*gui,b*gui);
        int step=dy>0 ? 5 : dy<0 ? -5 : 0;
        Style style=style();
        if (Overlay.CARD.equals(name)) style.cardScale=Math.clamp(style.cardScale+step,50,200);
        if (Overlay.LYRICS.equals(name)) style.lyricsScale=Math.clamp(style.lyricsScale+step,60,300);
        return true;
    }
}
