package otw.music;

import java.util.List;
import java.util.function.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import otw.music.Style.*;
import otw.music.Ui.Face;
import static otw.music.Ui.*;

/** The page of the panel for the look of the card and the lyrics, with a preview of the result. */
final class LookPage {
    static final int LOOKS=0, CARD=1, LYRICS=2, WORLD=3, MORE=4;
    private static final String[] TABS={"Gaya","Kartu","Lirik","3D","Lainnya"};
    private final Music music;
    private final MusicPanel panel;
    private final Track sample=Track.sample();
    private final LyricsView floating=new LyricsView();
    private final java.util.Random dice=new java.util.Random();
    int tab;

    LookPage(Music music,MusicPanel panel) { this.music=music; this.panel=panel; }

    private Style.Store looks() { return music.lyricsHud.looks; }
    private Style style() { return looks().style; }
    private Track song() {
        Track playing=music.lyricsHud.playing();
        return playing!=null && !playing.lines.isEmpty() ? playing : sample;
    }

    void draw(GuiGraphicsExtractor g) {
        text(g,"Tampilan",panel.cx,panel.y+dp(50),TITLE,TEXT);
        int right=panel.cx+panel.cw, box=dp(32), top=panel.y+dp(26);
        for (int i=TABS.length-1;i>=0;i--) {
            int id=i, w=Math.round(Ui.width(TABS[i],BODY))+dp(24);
            right-=w;
            chip(g,TABS[i],right,top,w,box,tab==i,()->{ tab=id; panel.toTop(); });
            right-=dp(6);
        }
        int from=panel.y+dp(74);
        if (tab!=MORE) {
            int tall=panel.ch>dp(430) ? dp(158) : dp(104);
            preview(g,panel.cx,from,panel.cw,tall);
            from+=tall+dp(8);
        }
        int at=panel.view(g,from)+dp(4);
        panel.close(g,switch (tab) {
            case LOOKS -> looks(g,at);
            case CARD -> card(g,at);
            case LYRICS -> lyrics(g,at);
            case WORLD -> world(g,at);
            default -> more(g,at);
        });
    }

    // Preview ------------------------------------------------------------------

    private void preview(GuiGraphicsExtractor g,int x,int y,int w,int h) {
        g.fillGradient(x,y,x+w,y+h,0xFF4A6072,0xFF6E7F63); // something like a landscape, to judge see-through parts
        g.enableScissor(x,y,x+w,y+h);
        var pose=g.pose();
        pose.pushMatrix();
        pose.translate(x,y);
        int width=Ui.width, height=Ui.height;
        try {
            Ui.width=w; Ui.height=h;
            Style shown=style().copy();
            shown.showCard=true; shown.showLyrics=tab!=CARD; shown.world3d=false; shown.showToast=shown.infoFps=shown.infoPing=shown.infoClock=false;
            boolean small=h<dp(130);
            if (tab==WORLD) {
                Face face=new Face(shown.worldFont.family,small?22:30);
                var paint=new LyricsView.Paint(face,music.lyricsHud.overlay.accent(shown.worldColor,song()),shown.worldEffect,shown.worldEffectStrength/100f,
                    Align.CENTER,Change.POP,false,shown.uppercase,shown.boldActive,shown.karaoke,false,false,true,true,shown.chorusMoments,.36f);
                floating.draw(g,song(),song().now(music.lyricsHud.offsetMs),dp(24),0,w-dp(48),h,paint);
            } else {
                shown.cardX=0; shown.cardY=.5f; shown.lyricsX=1; shown.lyricsY=.5f;
                if (tab==CARD) shown.cardX=.5f;
                int most=shown.cardStyle==Card.POSTER ? small?26:46 : small?90:130;
                shown.cardScale=Math.min(shown.cardScale,most);
                if (tab==LYRICS) { shown.showCard=false; shown.lyricsX=.5f; }
                if (shown.lyricsPlacement!=Placement.BELOW_CARD || tab==LYRICS || shown.cardStyle!=Card.CARD && shown.cardStyle!=Card.GLASS || small) {
                    shown.lyricsPlacement=Placement.CUSTOM;
                    shown.lyricsScale=Math.min(shown.lyricsScale,small?100:150);
                }
                shown.contextLines=Math.min(shown.contextLines,small || tab==LOOKS ? 1 : 2);
                music.lyricsHud.overlay.draw(g,song(),shown,false);
            }
        } finally {
            Ui.width=width; Ui.height=height;
            pose.popMatrix();
            g.disableScissor();
        }
        if (tab==WORLD) {
            int bw=Math.round(Ui.width("Coba di dunia",BODY))+dp(30);
            panel.button(g,"Coba di dunia",x+w-bw-dp(10),y+h-dp(44),true,()->{
                music.lyricsHud.world.trial();
                Minecraft.getInstance().gui.setScreen(null);
            });
        } else {
            int bw=Math.round(Ui.width("Atur posisi",BODY))+dp(30);
            panel.button(g,"Atur posisi",x+w-bw-dp(10),y+h-dp(44),false,this::edit);
        }
    }
    void edit() { Minecraft.getInstance().gui.setScreen(new HudEditor(music,panel)); }

    // Controls -----------------------------------------------------------------

    private void chip(GuiGraphicsExtractor g,String text,int x,int y,int w,int h,boolean on,Runnable action) {
        boolean hover=panel.over(x,y,w,h);
        rect(g,x,y,w,h,h/2,on ? TEXT : hover?0xFF2D3036:RAISED);
        centred(g,text,x,y+h/2,w,BODY,on?INK:hover?TEXT:0xFFC9CDD4);
        panel.hit(x,y,w,h,action);
    }
    private int name(GuiGraphicsExtractor g,String text,int top) {
        text(g,text,panel.cx,middle(top+dp(16),STRONG),STRONG,TEXT);
        return top+dp(32);
    }
    private <E extends Enum<E> & Named> int choice(GuiGraphicsExtractor g,int top,String name,E[] values,E current,Consumer<E> set) {
        top=name(g,name,top);
        int x=panel.cx, box=dp(32), gap=dp(7);
        for (E value:values) {
            Face face=value instanceof Lettering font ? new Face(font.family,14.5f) : BODY;
            int w=Math.round(Ui.width(value.label(),face))+dp(26);
            if (x+w>panel.cx+panel.cw) { x=panel.cx; top+=box+gap; }
            boolean on=value==current;
            if (value instanceof Lettering || value instanceof Effect) {
                boolean hover=panel.over(x,top,w,box);
                rect(g,x,top,w,box,box/2,hover?0xFF2D3036:RAISED);
                if (on) frame(g,x,top,w,box,box/2,Math.max(1,dp(1.6f)),ACCENT);
                if (value instanceof Effect effect) sample(g,effect,value.label(),x+dp(13),top+box/2,STRONG,0xF4F5F7);
                else text(g,value.label(),x+dp(13),middle(top+box/2,face),face,on||hover?TEXT:0xFFC9CDD4);
                panel.hit(x,top,w,box,()->set.accept(value));
            } else chip(g,value.label(),x,top,w,box,on,()->set.accept(value));
            x+=w+gap;
        }
        return top+box+dp(14);
    }
    private static void sample(GuiGraphicsExtractor g,Effect effect,String text,int x,int mid,Face face,int rgb) {
        var letters=Fx.Letters.of(text,true,face);
        Fx.draw(effect,.7f,0xFF000000|rgb,letters,null,face.px(),System.nanoTime()/1e9%100000,new LyricsView.ScreenPen(g,x,middle(mid,face),face),false);
    }
    private int colours(GuiGraphicsExtractor g,int top,String name,Accent current,Consumer<Accent> set) {
        top=name(g,name,top);
        int x=panel.cx, size=dp(28), gap=dp(10);
        for (Accent value:Accent.values()) {
            int rgb=music.lyricsHud.overlay.accent(value,song());
            boolean on=value==current, hover=panel.over(x,top,size,size);
            if (on || hover) frame(g,x-dp(3),top-dp(3),size+dp(6),size+dp(6),size,Math.max(1,dp(1.6f)),on?TEXT:0xFF4A4E57);
            rect(g,x,top,size,size,size/2,0xFF000000|rgb);
            if (value==Accent.ALBUM) icon(g,"note",x+size/2,top+size/2,15,INK);
            panel.hit(x-gap/2,top-dp(3),size+gap,size+dp(6),()->set.accept(value));
            x+=size+gap;
        }
        text(g,current.label(),x+dp(4),middle(top+size/2,SMALL),SMALL,SUB);
        return top+size+dp(18);
    }
    int slider(GuiGraphicsExtractor g,int top,String name,int value,String unit,int min,int max,int step,IntConsumer set) {
        int box=dp(42), mid=top+box/2, w=Math.min(dp(240),panel.cw*2/5), x=panel.cx+panel.cw-w-dp(52), bar=Math.max(3,dp(4)), knob=dp(14);
        label(g,name,panel.cx,mid,x-panel.cx-dp(16),STRONG,TEXT);
        int at=Math.round(w*(value-min)/(float)(max-min));
        rect(g,x,mid-bar/2,w,bar,bar/2,0xFF33363D);
        if (at>=bar) rect(g,x,mid-bar/2,at,bar,bar/2,ACCENT);
        rect(g,x+at-knob/2,mid-knob/2,knob,knob,knob/2,TEXT);
        String text=value+unit;
        Ui.live(g,text,panel.cx+panel.cw-Ui.width(text,SMALL),middle(mid,SMALL),SMALL,SUB);
        panel.hit(x-dp(8),top,w+dp(16),box,()->panel.slide(x,w,min,max,step,set));
        return top+box;
    }
    private int toggle(GuiGraphicsExtractor g,int top,String name,boolean on,Consumer<Boolean> set) {
        int box=dp(42), mid=top+box/2;
        label(g,name,panel.cx,mid,panel.cw-dp(60),STRONG,TEXT);
        panel.knob(g,mid,on);
        panel.hit(panel.cx,top,panel.cw,box,()->set.accept(!on));
        return top+box;
    }

    // Tabs ---------------------------------------------------------------------

    private int looks(GuiGraphicsExtractor g,int top) {
        int columns=panel.cw>dp(560) ? 4 : 3, gap=dp(9), w=(panel.cw-gap*(columns-1))/columns, h=dp(58);
        Look[] all=Look.values();
        for (int i=0;i<all.length;i++) {
            Look look=all[i];
            int x=panel.cx+i%columns*(w+gap), y=top+i/columns*(h+gap);
            boolean hover=panel.over(x,y,w,h);
            rect(g,x,y,w,h,dp(10),hover?HOVER:RAISED);
            Face face=new Face(look.font.family,18);
            int wide=Math.round(Ui.width(look.label(),face));
            if (wide>w-dp(16)) { face=new Face(look.font.family,15); wide=Math.round(Ui.width(look.label(),face)); }
            sample(g,look.effect,look.label(),x+(w-wide)/2,y+h/2,face,look.rgb);
            panel.hit(x,y,w,h,()->looks().look(look.on(style())));
        }
        top+=(all.length+columns-1)/columns*(h+gap)+dp(8);
        int x=panel.cx;
        x+=panel.button(g,"Acak",x,top,true,()->looks().look(Style.surprise(style(),dice)))+dp(8);
        if (looks().before!=null) x+=panel.button(g,"Kembalikan gayaku",x,top,false,()->looks().undo())+dp(8);
        if (java.nio.file.Files.exists(looks().rival())) panel.button(g,"Impor dari LyricsPlus",x,top,false,()->
            music.msg(looks().adopt()?"Pengaturan LyricsPlus disalin.":"Pengaturan LyricsPlus tidak terbaca."));
        top+=dp(46);
        top=panel.toggle(g,top,"Gaya per lagu","Setiap lagu mendapat gaya sendiri, dan gayamu tetap tersimpan",style().lookPerSong,()->style().lookPerSong=!style().lookPerSong);
        top+=dp(14);
        panel.section(g,"Simpan dan bagikan",top);
        top+=dp(36);
        x=panel.cx;
        x+=panel.button(g,"Simpan profil",x,top,false,()->{ looks().keep(); music.msg("Profil disimpan."); })+dp(8);
        x+=panel.button(g,"Salin kode",x,top,false,()->{
            Minecraft.getInstance().keyboardHandler.setClipboard(style().code());
            music.msg("Kode gaya disalin. Kirim ke teman lewat chat.");
        })+dp(8);
        panel.button(g,"Tempel kode",x,top,false,()->
            music.msg(looks().paste(Minecraft.getInstance().keyboardHandler.getClipboard())?"Gaya dari kode dipakai.":"Papan klip tidak berisi kode gaya."));
        top+=dp(46);
        for (String name:List.copyOf(looks().profiles.keySet())) {
            int row=dp(38);
            boolean hover=panel.over(panel.cx-dp(8),top,panel.cw+dp(16),row);
            if (hover) rect(g,panel.cx-dp(8),top,panel.cw+dp(16),row,dp(10),RAISED);
            label(g,name,panel.cx,top+row/2,panel.cw-dp(40),BODY,TEXT);
            panel.hit(panel.cx-dp(8),top,panel.cw+dp(16),row,()->looks().paste(looks().profiles.get(name)));
            panel.iconButton(g,"close",panel.cx+panel.cw-dp(12),top+row/2,13,SUB,()->looks().profiles.remove(name));
            top+=row;
        }
        return top;
    }

    private int card(GuiGraphicsExtractor g,int top) {
        Style s=style();
        top=toggle(g,top,"Tampilkan kartu lagu",s.showCard,on->style().showCard=on)+dp(6);
        top=choice(g,top,"Bentuk",Card.values(),s.cardStyle,v->style().cardStyle=v);
        top=colours(g,top,"Warna",s.accent,v->style().accent=v);
        top=slider(g,top,"Ukuran",s.cardScale,"%",50,200,5,v->style().cardScale=v);
        top=slider(g,top,"Lebar",s.cardWidth,"%",60,180,5,v->style().cardWidth=v);
        top=slider(g,top,"Kepekatan latar",s.cardOpacity,"%",0,100,4,v->style().cardOpacity=v);
        top=toggle(g,top,"Garis tepi",s.cardBorder,on->style().cardBorder=on);
        top=toggle(g,top,"Sampul",s.showCover,on->style().showCover=on);
        top=toggle(g,top,"Bilah lagu",s.showProgress,on->style().showProgress=on);
        if (s.showProgress) top=choice(g,top,"Bentuk bilah",Progress.values(),s.progressStyle,v->style().progressStyle=v);
        top=toggle(g,top,"Waktu",s.showTimes,on->style().showTimes=on);
        if (s.showTimes) top=toggle(g,top,"Tampilkan sisa waktu",s.timeRemaining,on->style().timeRemaining=on);
        top=toggle(g,top,"Equalizer",s.showEqualizer,on->style().showEqualizer=on);
        return toggle(g,top,"Sumber lagu",s.showSource,on->style().showSource=on);
    }

    private int lyrics(GuiGraphicsExtractor g,int top) {
        Style s=style();
        top=toggle(g,top,"Tampilkan lirik di layar",s.showLyrics,on->style().showLyrics=on)+dp(6);
        top=choice(g,top,"Font",Lettering.values(),s.lyricsFont,v->style().lyricsFont=v);
        top=choice(g,top,"Efek",Effect.values(),s.lyricsFx,v->style().lyricsFx=v);
        if (s.lyricsFx!=Effect.NONE) top=slider(g,top,"Kekuatan efek",s.lyricsFxStrength,"%",10,100,5,v->style().lyricsFxStrength=v)+dp(6);
        top=colours(g,top,"Warna",s.lyricsColor,v->style().lyricsColor=v);
        top=slider(g,top,"Ukuran",s.lyricsScale,"%",60,300,5,v->style().lyricsScale=v);
        top=slider(g,top,"Baris berikutnya",s.contextLines,"",0,6,1,v->style().contextLines=v)+dp(6);
        top=choice(g,top,"Tempat",Placement.values(),s.lyricsPlacement,v->style().lyricsPlacement=v);
        top=choice(g,top,"Rata",Align.values(),s.lyricsAlign,v->style().lyricsAlign=v);
        top=choice(g,top,"Pergantian baris",Change.values(),s.lyricsAnim,v->style().lyricsAnim=v);
        top=toggle(g,top,"Latar di belakang lirik",s.lyricsBackground,on->style().lyricsBackground=on);
        if (s.lyricsBackground) top=slider(g,top,"Kepekatan latar",s.lyricsBgOpacity,"%",0,100,4,v->style().lyricsBgOpacity=v);
        top=toggle(g,top,"Nyala per suku kata",s.karaoke,on->style().karaoke=on);
        top=toggle(g,top,"Baris sebelumnya",s.showPreviousLine,on->style().showPreviousLine=on);
        top=toggle(g,top,"Huruf besar semua",s.uppercase,on->style().uppercase=on);
        top=toggle(g,top,"Pertebal baris yang dinyanyikan",s.boldActive,on->style().boldActive=on);
        top=toggle(g,top,"Garis waktu di bawah baris",s.lineProgress,on->style().lineProgress=on);
        top=toggle(g,top,"Hitung mundur saat jeda lagu",s.instrumentalCountdown,on->style().instrumentalCountdown=on);
        return toggle(g,top,"Reff lebih besar",s.chorusMoments,on->style().chorusMoments=on);
    }

    private int world(GuiGraphicsExtractor g,int top) {
        Style s=style();
        top=panel.toggle(g,top,"Lirik 3D","Lirik melayang di dunia, hanya kamu yang melihatnya",s.world3d,()->style().world3d=!style().world3d);
        top=toggle(g,top,"Sembunyikan lirik di layar",s.worldHideFlat,on->style().worldHideFlat=on)+dp(6);
        top=choice(g,top,"Font",Lettering.values(),s.worldFont,v->style().worldFont=v);
        top=choice(g,top,"Efek",Effect.values(),s.worldEffect,v->style().worldEffect=v);
        if (s.worldEffect!=Effect.NONE) top=slider(g,top,"Kekuatan efek",s.worldEffectStrength,"%",10,100,5,v->style().worldEffectStrength=v)+dp(6);
        top=colours(g,top,"Warna",s.worldColor,v->style().worldColor=v);
        top=choice(g,top,"Bentuk",Shape.values(),s.worldShape,v->style().worldShape=v);
        if (s.worldShape==Shape.NORMAL) {
            top=choice(g,top,"Tempat",Spot.values(),s.worldPlacement,v->style().worldPlacement=v);
            top=choice(g,top,"Susunan",Layout.values(),s.worldLayout,v->style().worldLayout=v);
        }
        top=slider(g,top,"Jarak",s.worldDistance," blok",4,40,1,v->style().worldDistance=v);
        top=slider(g,top,"Ukuran",s.worldScale,"%",40,300,5,v->style().worldScale=v);
        top=slider(g,top,"Kepekatan",s.worldOpacity,"%",20,100,5,v->style().worldOpacity=v);
        top=toggle(g,top,"Cahaya dan bayangan lembut",s.worldLight,on->style().worldLight=on);
        top=toggle(g,top,"Animasi",s.worldAnimate,on->style().worldAnimate=on)+dp(6);
        if (s.worldAnimate) {
            top=choice(g,top,"Cara muncul",Enter.values(),s.worldEnter,v->style().worldEnter=v);
            top=choice(g,top,"Cara hilang",Exit.values(),s.worldExit,v->style().worldExit=v);
        }
        top=toggle(g,top,"Huruf balok",s.solid3d,on->style().solid3d=on);
        if (s.solid3d) top=slider(g,top,"Tebal balok",s.solidDepth,"",1,12,1,v->style().solidDepth=v);
        top=toggle(g,top,"Gema di belakang huruf",s.worldEcho,on->style().worldEcho=on);
        top=toggle(g,top,"Huruf runtuh setelah dinyanyikan",s.worldCrumble,on->style().worldCrumble=on);
        top=toggle(g,top,"Tinggalkan jejak baris lama",s.worldTrail,on->style().worldTrail=on);
        top=toggle(g,top,"Huruf menghindari bidikan",s.worldDodge,on->style().worldDodge=on);
        top=toggle(g,top,"Baris berikutnya",s.worldNextLine,on->style().worldNextLine=on);
        top=toggle(g,top,"Judul di awal lagu",s.worldTitle,on->style().worldTitle=on);
        top=toggle(g,top,"Reff lebih besar",s.chorusMoments,on->style().chorusMoments=on);
        top=toggle(g,top,"Cari tempat yang tidak tertutup blok",s.worldAvoidBlocks,on->style().worldAvoidBlocks=on);
        top=toggle(g,top,"Terlihat menembus blok",s.worldThroughWalls,on->style().worldThroughWalls=on);
        top=toggle(g,top,"Muncul lebih jauh saat terbang atau berkendara",s.worldElytra,on->style().worldElytra=on);
        return toggle(g,top,"Partikel saat hujan, di air, Nether, dan End",s.worldReactive,on->style().worldReactive=on);
    }

    private int more(GuiGraphicsExtractor g,int top) {
        Style s=style();
        panel.section(g,"Kapan ditampilkan",top);
        top+=dp(30);
        top=toggle(g,top,"Sembunyikan saat lagu dijeda",s.hideWhenPaused,on->style().hideWhenPaused=on);
        top=toggle(g,top,"Sembunyikan saat membuka menu atau inventory",s.hideInMenus,on->style().hideInMenus=on);
        top=toggle(g,top,"Samarkan sebentar saat terkena serangan",s.fadeOnDamage,on->style().fadeOnDamage=on)+dp(16);
        panel.section(g,"Pemberitahuan lagu",top);
        top+=dp(30);
        top=panel.toggle(g,top,"Tampilkan saat lagu berganti","Sampul dan judul muncul sebentar",s.showToast,()->style().showToast=!style().showToast);
        if (s.showToast) top=slider(g,top,"Lama tampil",s.toastSeconds," dtk",2,12,1,v->style().toastSeconds=v);
        top+=dp(16);
        panel.section(g,"AFK Cinematic",top);
        panel.button(g,"Preview 30 dtk",panel.cx+panel.cw-dp(148),top-dp(8),false,()->{
            panel.onClose();
            music.lyricsHud.preview(Minecraft.getInstance());
        });
        top+=dp(38);
        top=panel.toggle(g,top,"Lirik layar penuh saat diam","Hilang begitu kamu bergerak atau terkena serangan",s.afkVideo,()->style().afkVideo=!style().afkVideo);
        if (s.afkVideo) {
            top=slider(g,top,"Mulai setelah diam",s.afkSeconds," dtk",10,300,10,v->style().afkSeconds=v);
            top=toggle(g,top,"Kamera otomatis",s.autoCamera,v->style().autoCamera=v);
            if (s.autoCamera) {
                top=choice(g,top,"Gaya kamera",Direction.values(),s.cameraStyle,v->style().cameraStyle=v);
                if (s.cameraStyle!=Direction.STATIC) {
                    top=choice(g,top,"Fokus kamera",Focus.values(),s.cameraFocus,v->style().cameraFocus=v);
                    top=choice(g,top,"Kecepatan kamera",Speed.values(),s.cameraSpeed,v->style().cameraSpeed=v);
                    top=toggle(g,top,"Pergantian sudut otomatis",s.shotSeconds==0,v->style().shotSeconds=v?0:12);
                    if (s.shotSeconds!=0) top=slider(g,top,"Durasi tiap sudut",s.shotSeconds," dtk",8,30,1,v->style().shotSeconds=v);
                    top=toggle(g,top,"Posisi lirik adaptif",s.adaptiveText,v->style().adaptiveText=v);
                }
            }
            top=slider(g,top,"Kedalaman lirik 3D",s.afkDepth,"%",0,100,5,v->style().afkDepth=v);
            top=slider(g,top,"Vignette",s.vignetteStrength,"%",0,100,5,v->style().vignetteStrength=v);
            top=toggle(g,top,"Ikuti dinamika musik",s.musicSync,v->style().musicSync=v);
            top=toggle(g,top,"Sembunyikan HUD",s.cinematicHideHud,v->style().cinematicHideHud=v);
        }
        top+=dp(16);
        panel.section(g,"Info kecil di layar",top);
        top+=dp(30);
        top=toggle(g,top,"FPS",s.infoFps,on->style().infoFps=on);
        top=toggle(g,top,"Ping",s.infoPing,on->style().infoPing=on);
        top=toggle(g,top,"Jam",s.infoClock,on->style().infoClock=on);
        if (s.infoClock) top=toggle(g,top,"Format 24 jam",s.clock24,on->style().clock24=on);
        panel.button(g,"Atur posisi",panel.cx,top+dp(12),false,this::edit);
        return top+dp(50);
    }
}
