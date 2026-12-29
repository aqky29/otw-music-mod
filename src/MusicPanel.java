package otw.music;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import otw.music.Music.QueueItem;
import static com.mojang.blaze3d.platform.InputConstants.KEY_F1;
import static com.mojang.blaze3d.platform.InputConstants.KEY_F6;
import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
import static otw.music.Ui.*;

final class MusicPanel extends Screen {
    static final int HOME=0, SEARCH=1, PLAYLIST=2, LYRICS=3, LOOK=4, SETTINGS=5, QUEUE=6, STATS=7, SOURCES=8, SONG_SOURCE=9;
    private static final String[] NAMES={"Beranda","Cari","Playlist","Lirik","Tampilan","Pengaturan"};
    private static final String[] ICONS={"home","search","library","lyrics","look","settings"};
    private static final String[][] EXPLORE={
        {"Lagu baru","lagu baru Indonesia"},{"Semangat","energetic workout"},{"Santai","chill acoustic"},
        {"Bahagia","feel good pop"},{"Fokus","lofi focus"},{"Romantis","lagu romantis"},{"Malam","late night chill"},
        {"Pop","Pop music"},{"Indie","Indie music"},{"R&B","R&B music"},{"K-Pop","K-Pop music"},{"Jazz","Jazz music"},{"Rock","Rock music"}};

    private final Music music;
    private final List<Hit> hits=new ArrayList<>();
    private record Hit(int x,int y,int w,int h,Runnable action) {
        boolean contains(double a,double b) { return a>=x && a<x+w && b>=y && b<y+h; }
    }

    // Panel geometry in physical pixels.
    int x,y,w,h,side,bar,cx,cy,cw,ch;
    private int mx,my,clipTop,clipBottom;
    private int page,serial,limit,firstList;
    private String revealed;
    private float scroll,wanted;
    private long lastFrame,deadline;
    private EditBox query,zoneName;
    private QuickZone quick;
    private String selected="Favorit",term="",message="";
    private boolean creating,pending,pressedHere,awaitingImport;
    private final LookPage look;
    /** The slider that follows the pointer while the button is down. */
    private record Slide(int x,int w,int min,int max,int step,java.util.function.IntConsumer set,Runnable drop) {}
    private Slide held;
    /** Milliseconds under the pointer while the bar of the song is held, or -1. */
    private int seeking=-1;
    private List<QueueItem> results=List.of();
    /** The source of lyrics that follows the pointer while the button is down. */
    private LyricSource lifted;
    private int liftedAt;
    private boolean resorted;
    /** What the sources have for the song with this key. */
    private String checked;
    private Track confirmPaste;
    private long confirmUntil;
    private Map<String,String> kinds;
    private float lapse;

    MusicPanel(Music music) { super(Component.literal("OTW Music")); this.music=music; look=new LookPage(music,this); }
    @Override public boolean isPauseScreen() { return false; }

    private void arrange() {
        measure(width,height);
        w=Math.min(dp(940),Ui.width-dp(24));
        h=Math.min(dp(600),Ui.height-dp(24));
        x=(Ui.width-w)/2; y=(Ui.height-h)/2;
        side=dp(w<dp(800)?164:196);
        bar=dp(80);
        cx=x+side+dp(28); cw=w-side-dp(56);
        cy=y; ch=h-bar;
    }

    @Override protected void init() {
        arrange();
        music.panelOpen=true;
        // Holds focus, input and selection. The panel draws the text itself.
        String previous=query==null?"":query.getValue();
        query=addWidget(new EditBox(font,cx/gui,(y+dp(20))/gui,cw/gui,dp(44)/gui,Component.literal("Cari atau beri nama playlist")));
        query.setBordered(false);
        query.setMaxLength(512);
        query.setValue(previous);
        query.setResponder(this::typed);
        String oldName=zoneName==null?"":zoneName.getValue();
        zoneName=addWidget(new EditBox(font,0,0,Math.max(1,dp(350)/gui),Math.max(1,dp(42)/gui),Component.literal("Nama zona")));
        zoneName.setBordered(false);
        zoneName.setMaxLength(32);
        zoneName.setValue(oldName);
        zoneName.setResponder(name->{
            if (quick!=null) { quick.error=""; quick.confirmed=null; }
        });
        for (int i=0;i<NAMES.length;i++) {
            int tab=i, at=navTop(i);
            addWidget(Button.builder(Component.literal(NAMES[i]),button->go(tab))
                .bounds((x+dp(12))/gui,at/gui,(side-dp(24))/gui,dp(36)/gui).build());
        }
        fieldState();
    }
    @Override public void removed() {
        serial++;
        music.panelOpen=false;
        useSources();
        music.lyricsHud.looks.poll(true);
        super.removed();
    }

    private void fieldState() {
        query.setVisible(quick==null && (page==SEARCH || creating));
        zoneName.setVisible(quick!=null);
        setFocused(quick!=null ? zoneName : query.isVisible() ? query : null);
    }
    private void go(int tab) {
        creating=false;
        awaitingImport=false;
        useSources();
        checked=null;
        page=tab;
        scroll=wanted=0;
        if (tab==SEARCH) { query.setValue(term); typed(term); }
        fieldState();
    }
    void toTop() { scroll=wanted=0; }
    void slide(int x,int w,int min,int max,int step,java.util.function.IntConsumer set) { held=new Slide(x,w,min,max,step,set,()->{}); }
    /** Follows the pointer from the click until the button is up. */
    private void drag(double at) {
        float part=(float)Math.clamp((at-held.x)/held.w,0,1);
        held.set.accept(Math.clamp(held.min+Math.round(part*(held.max-held.min)/held.step)*held.step,held.min,held.max));
    }
    private void typed(String text) {
        if (creating || page!=SEARCH) return;
        term=text.strip();
        serial++;
        scroll=wanted=0;
        results=List.of();
        pending=!term.isEmpty();
        message=pending ? "Mencari…" : "";
        deadline=System.nanoTime()+350_000_000L;
    }
    @Override public void tick() {
        if (awaitingImport && music.importStatus.isEmpty()) {
            awaitingImport=false;
            if (creating && music.library.playlists.containsKey(music.importedName)) open(music.importedName);
        }
        if (!pending || page!=SEARCH || System.nanoTime()<deadline) return;
        pending=false;
        int id=serial;
        music.lookup(term,list->{
            if (serial!=id) return;
            results=list==null ? List.of() : List.copyOf(list);
            message=list==null ? "Pencarian gagal. Coba lagi." : list.isEmpty() ? "Lagu tidak ditemukan" : "";
        });
    }
    private void find(String text) {
        term=text;
        go(SEARCH);
        deadline=0;
    }
    private void submit() {
        if (creating) {
            String name=query.getValue().strip();
            if (name.isEmpty()) return;
            if (name.contains("://") || name.startsWith("spotify:")) {
                try {
                    var source=PlaylistImport.parse(name);
                    music.importPlaylist(source);
                    awaitingImport=!music.importStatus.isEmpty();
                } catch (IllegalArgumentException bad) { music.msg("Gunakan tautan playlist Spotify atau YouTube Music."); }
                return;
            }
            music.library.playlists.putIfAbsent(name,new ArrayList<>());
            music.saveLibrary();
            selected=name;
            go(PLAYLIST);
        } else if (!results.isEmpty()) music.choose(results.getFirst(),results);
        else { typed(query.getValue()); deadline=0; }
    }

    // Library ----------------------------------------------------------------

    private List<QueueItem> playlist() {
        if (!music.library.playlists.containsKey(selected)) selected="Favorit";
        return music.library.playlists.get(selected);
    }
    private void toggle(QueueItem item) {
        if (!playlist().remove(item)) playlist().add(item);
        music.saveLibrary();
    }
    private void cycle() {
        var names=new ArrayList<>(music.library.playlists.keySet());
        selected=names.get((names.indexOf(selected)+1)%names.size());
    }
    private void open(String name) { selected=name; go(PLAYLIST); }
    private void mix() {
        if (music.library.recent.isEmpty()) { go(SEARCH); return; }
        var picks=new ArrayList<>(music.library.recent);
        java.util.Collections.shuffle(picks);
        music.choose(picks.getFirst(),picks);
    }
    private void replay() {
        if (music.library.recent.isEmpty()) go(SEARCH);
        else music.playList(music.library.recent,0);
    }
    private void zone() {
        if (music.inZone()) { go(QUEUE); return; }
        var songs=music.zoneSongs();
        if (songs.isEmpty()) { go(SETTINGS); return; }
        term="";
        go(SEARCH);
        pending=false;
        serial++;
        results=List.copyOf(songs);
    }
    private void playPause() {
        Audio audio=music.audio;
        if (!audio.playing && !audio.buffering && music.lyricsHud.playing()!=null) music.media.send("toggle");
        else if (audio.playing || audio.buffering) music.command(audio.paused?"resume":"pause");
        else if (page==PLAYLIST && !playlist().isEmpty()) music.playList(playlist(),0);
        else if (page==SEARCH && !results.isEmpty()) music.choose(results.getFirst(),results);
        else mix();
    }

    // Input ------------------------------------------------------------------

    @Override public boolean keyPressed(KeyEvent event) {
        if (quick!=null) {
            if (event.key()==com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) closeQuick();
            else if (event.isConfirmation()) submitQuick();
            else if (!quick.sending) zoneName.keyPressed(event);
            return true;
        }
        if (event.key()>=KEY_F1 && event.key()<=KEY_F6) { go(event.key()-KEY_F1); return true; }
        if (query.isVisible() && event.isConfirmation()) { submit(); return true; }
        return super.keyPressed(event);
    }
    private int navTop(int tab) { return y+dp(62)+tab*dp(38); }
    /** Works before the first frame too, because the menu never moves. */
    int navAt(double px,double py) {
        if (quick!=null) return -1;
        if (px<x+dp(12) || px>=x+side-dp(12)) return -1;
        for (int i=0;i<NAMES.length;i++) if (py>=navTop(i) && py<navTop(i)+dp(36)) return i;
        return -1;
    }
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean twice) {
        if (event.button()!=MOUSE_BUTTON_LEFT || quick!=null && quick.sending) return true;
        pressedHere=true;
        double px=event.x()*gui, py=event.y()*gui;
        int tab=navAt(px,py);
        if (tab>=0) { sound(); go(tab); return true; }
        mx=(int)px; my=(int)py; // newer than the last frame
        for (int i=hits.size()-1;i>=0;i--) if (hits.get(i).contains(px,py)) {
            hits.get(i).action.run();
            if (held==null) sound(); else drag(px);
            return true;
        }
        return true;
    }
    private void sound() {
        if (music.lyricsHud.looks.style.uiSounds && minecraft!=null) AbstractWidget.playButtonClickSound(minecraft.getSoundManager());
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button()==MOUSE_BUTTON_LEFT) {
            boolean missed=!pressedHere;
            pressedHere=false;
            if (held!=null) { drag(event.x()*gui); held.drop.run(); }
            held=null;
            if (lifted!=null) { lifted=null; music.savePreferences(); }
            int tab=navAt(event.x()*gui,event.y()*gui);
            if (missed && tab>=0) { go(tab); return true; }
        }
        return super.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double a,double b,double dx,double dy) {
        if (dy==0 || quick!=null) return true;
        if (a*gui<x+side && b*gui<y+h-bar) firstList-=dy>0?1:-1;
        else if (b*gui>y+h-bar) volume(music.audio.volume+(dy>0?5:-5));
        else wanted=Math.clamp(wanted-(float)dy*dp(56),0,limit);
        return true;
    }
    private void volume(int value) {
        music.audio.volume=Math.clamp(value,0,100);
        if (value>0) music.audio.muted=false;
    }

    // Painting ---------------------------------------------------------------

    /** Fabric 26.3 passes the pointer. 26.4 keeps it in the extractor. */
    public void extractRenderState(GuiGraphicsExtractor g,int a,int b,float tick) { frame(g,a,b); }
    public void extractRenderState(GuiGraphicsExtractor g) {
        try { frame(g,(int)g.getClass().getMethod("mouseX").invoke(g),(int)g.getClass().getMethod("mouseY").invoke(g)); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private void frame(GuiGraphicsExtractor g,int a,int b) {
        begin(g);
        try { paint(g,a*gui+gui/2,b*gui+gui/2); }
        finally { end(g); }
    }

    boolean over(int bx,int by,int bw,int bh) {
        return mx>=bx && mx<bx+bw && my>=Math.max(by,clipTop) && my<Math.min(by+bh,clipBottom);
    }
    void hit(int bx,int by,int bw,int bh,Runnable action) {
        int top=Math.max(by,clipTop), end=Math.min(by+bh,clipBottom);
        if (top<end) hits.add(new Hit(bx,top,bw,end-top,action));
    }

    void iconButton(GuiGraphicsExtractor g,String name,int centre,int middle,float size,int color,Runnable action) {
        int box=dp(size+14);
        boolean hover=action!=null && over(centre-box/2,middle-box/2,box,box);
        if (hover) rect(g,centre-box/2,middle-box/2,box,box,box/2,HOVER);
        icon(g,name,centre,middle,size,action==null?0xFF3D4148:hover && color==SUB?TEXT:color);
        if (action!=null) hit(centre-box/2,middle-box/2,box,box,action);
    }
    int button(GuiGraphicsExtractor g,String text,int bx,int by,boolean primary,Runnable action) {
        int bw=Math.round(Ui.width(text,BODY))+dp(30), bh=dp(34);
        boolean hover=over(bx,by,bw,bh);
        rect(g,bx,by,bw,bh,bh/2,primary ? hover?0xFFFFFFFF:TEXT : hover?0xFF2D3036:HOVER);
        centred(g,text,bx,by+bh/2,bw,BODY,primary?INK:TEXT);
        hit(bx,by,bw,bh,action);
        return bw;
    }
    private static int buttonWidth(String text) { return Math.round(Ui.width(text,BODY))+dp(30); }

    private void paint(GuiGraphicsExtractor g,int a,int b) {
        arrange();
        mx=a; my=b;
        hits.clear();
        clipTop=0; clipBottom=Ui.height;
        long now=System.nanoTime();
        lapse=Math.min(.1f,(now-lastFrame)/1e9f);
        scroll+=(wanted-scroll)*(1-(float)Math.exp(-lapse*18));
        if (Math.abs(wanted-scroll)<.5f) scroll=wanted;
        lastFrame=now;
        if (held!=null) drag(mx);

        g.fill(0,0,Ui.width,Ui.height,0x99070809);
        rect(g,x,y,w,h,dp(16),BG);
        g.fill(x+side,y,x+side+1,y+h-bar,LINE);
        g.fill(x,y+h-bar,x+w,y+h-bar+1,LINE);
        sidebar(g);
        player(g);
        clipTop=cy; clipBottom=cy+ch;
        switch (page) {
            case HOME -> home(g);
            case SEARCH -> search(g);
            case PLAYLIST -> library(g);
            case LYRICS -> lyrics(g);
            case LOOK -> look.draw(g);
            case SETTINGS -> settings(g);
            case STATS -> stats(g);
            case SOURCES -> sources(g);
            case SONG_SOURCE -> songSource(g);
            default -> queue(g);
        }
        clipTop=0; clipBottom=Ui.height;
        if (quick!=null) {
            hits.clear();
            quickDialog(g);
        } else toast(g);
    }

    private void openQuick() {
        quick=music.quickDraft();
        if (quick==null) return;
        hits.clear();
        held=null;
        zoneName.setValue(music.availableZoneName());
        zoneName.moveCursorTo(0,false);
        zoneName.moveCursorTo(zoneName.getValue().length(),true);
        fieldState();
    }
    private void closeQuick() {
        if (quick!=null && quick.sending) return;
        quick=null;
        hits.clear();
        held=null;
        fieldState();
    }
    private void submitQuick() {
        if (quick==null || quick.sending) return;
        if (minecraft==null || minecraft.player==null || minecraft.level==null || minecraft.getCurrentServer()==null) {
            quick.error="Masuk ke server Minecraft untuk membuat zona.";
            return;
        }
        QuickZone draft=quick;
        music.createQuick(draft,zoneName.getValue().strip(),minecraft.level.dimension().identifier().toString(),
            minecraft.player.getX(),minecraft.player.getZ(),()->{ if (quick==draft) closeQuick(); });
    }
    private void quickDialog(GuiGraphicsExtractor g) {
        QuickZone q=quick;
        int width=Math.min(dp(456),Ui.width-dp(20)), high=Math.min(dp(470),Ui.height-dp(16));
        int bx=(Ui.width-width)/2, by=(Ui.height-high)/2, left=bx+dp(24), room=width-dp(48), end=left+room;
        g.fill(0,0,Ui.width,Ui.height,0xB206080A);
        rect(g,bx,by,width,high,dp(17),0xFF15171A);
        int cover=dp(48);
        Covers.draw(g,q.song.cover,left,by+dp(20),cover,dp(8));
        label(g,"Jadikan Zona",left+dp(62),by+dp(32),room-dp(100),HEADING,TEXT);
        label(g,q.song.title+(q.song.artist.isBlank()?"":" · "+q.song.artist),left+dp(62),by+dp(55),room-dp(76),SMALL,SUB);
        field(g,zoneName,left,by+dp(84),room,"pin","Nama zona");
        int row=(high-dp(219))/5, top=by+dp(135)+row/2;
        quickRange(g,left,end,top,"Ukuran",q.size," blok",4,512,n->q.size=n);
        quickRange(g,left,end,top+row,"Volume zona",q.volume,"%",0,100,n->q.volume=n);
        String time=LyricsHud.formatTime(q.song.elapsed()/1000);
        quickSwitch(g,left,end,top+row*2,"Lanjut dari "+time,q.resume,true,()->q.resume=!q.resume);
        String cue=q.pasted?"Bagikan teks tempelan dan offset":"Bagikan lirik dan offset";
        if (q.song.offsetMs!=0) cue+=" · "+(q.song.offsetMs>0?"+":"")+q.song.offsetMs+" ms";
        quickSwitch(g,left,end,top+row*3,cue,q.share,true,()->q.share=!q.share);
        String queue=q.tracks.size()==1?"Hanya lagu ini":"Sertakan antrean · "+q.tracks.size()+" lagu";
        if (q.skipped>0) queue+=" · "+q.skipped+" dilewati";
        quickSwitch(g,left,end,top+row*4,queue,q.queue,q.tracks.size()>1,()->q.queue=!q.queue);
        String note=q.pasted && q.share?"Teks tempelan dapat dibaca melalui server.":
            "Zona berpusat di posisimu. "+(q.queue?"Antrean akan diulang.":"Lagu akan diulang.");
        label(g,q.error.isEmpty()?note:q.error,left,by+high-dp(69),room,SMALL,q.error.isEmpty()?SUB:0xFFFFBA91);
        int bottom=by+high-dp(51);
        String action=q.sending?"Menyimpan…":q.confirmed==null?"Buat Zona":"Ganti Zona";
        int bw=buttonWidth(action), cancel=buttonWidth("Batal");
        if (!q.sending) button(g,"Batal",end-bw-dp(10)-cancel,bottom,false,this::closeQuick);
        button(g,action,end-bw,bottom,true,this::submitQuick);
    }

    private void quickSwitch(GuiGraphicsExtractor g,int left,int end,int mid,String title,boolean on,boolean enabled,Runnable action) {
        label(g,title,left,mid,end-left-dp(52),BODY,enabled?TEXT:FAINT);
        int tw=dp(38),th=dp(22),knob=th-dp(6);
        rect(g,end-tw,mid-th/2,tw,th,th/2,on?ACCENT:0xFF3A3D44);
        rect(g,on?end-knob-dp(3):end-tw+dp(3),mid-knob/2,knob,knob,knob/2,on?INK:enabled?TEXT:FAINT);
        if (enabled) hit(left,mid-dp(15),end-left,dp(30),action);
    }

    private void quickRange(GuiGraphicsExtractor g,int left,int end,int mid,String name,int value,String unit,int min,int max,
                            java.util.function.IntConsumer set) {
        label(g,name,left,mid,dp(110),BODY,TEXT);
        int sx=left+dp(154), sw=end-sx-dp(112), thick=dp(4);
        iconButton(g,"minus",sx-dp(22),mid,14,SUB,()->set.accept(Math.max(min,value-1)));
        iconButton(g,"plus",sx+sw+dp(22),mid,14,SUB,()->set.accept(Math.min(max,value+1)));
        int fill=Math.round(sw*(value-min)/(float)(max-min)), dot=dp(12);
        rect(g,sx,mid-thick/2,sw,thick,thick/2,0xFF393D42);
        if (fill>=thick) rect(g,sx,mid-thick/2,fill,thick,thick/2,ACCENT);
        rect(g,sx+fill-dot/2,mid-dot/2,dot,dot,dot/2,TEXT);
        hit(sx-dp(7),mid-dp(14),sw+dp(14),dp(28),()->slide(sx,sw,min,max,1,set));
        String amount=value+unit;
        Ui.live(g,amount,end-Ui.width(amount,SMALL),middle(mid,SMALL),SMALL,ACCENT);
    }

    private void toast(GuiGraphicsExtractor g) {
        long left=music.noticeUntil-System.currentTimeMillis();
        if (left<=0 || music.notice.isEmpty()) return;
        float fade=Math.min(1,left/250f);
        String text=fit(music.notice,SMALL,cw-dp(40));
        int tw=Math.round(Ui.width(text,SMALL))+dp(28), th=dp(32), tx=cx+(cw-tw)/2, ty=y+h-bar-dp(14)-th;
        // Fixed alpha steps keep the number of generated corner textures small.
        rect(g,tx,ty,tw,th,th/2,alpha(0xFF2D3036,Math.round(fade*5)/5f));
        centred(g,text,tx,ty+th/2,tw,SMALL,alpha(TEXT,fade));
    }

    private void sidebar(GuiGraphicsExtractor g) {
        int left=x+dp(12), inner=side-dp(24);
        text(g,"OTW Music",x+dp(24),middle(y+dp(34),HEADING),HEADING,TEXT);
        for (int i=0;i<NAMES.length;i++) {
            int top=navTop(i), box=dp(36);
            boolean active=page==i || page==SOURCES && i==SETTINGS || page==SONG_SOURCE && i==LYRICS, hover=over(left,top,inner,box);
            if (active) rect(g,left,top,inner,box,dp(8),HOVER);
            int ink=active || hover ? TEXT : SUB;
            icon(g,ICONS[i],left+dp(21),top+box/2,17,ink);
            label(g,NAMES[i],left+dp(40),top+box/2,inner-dp(46),BODY,ink);
        }
        int top=navTop(NAMES.length)+dp(22), end=y+h-bar-dp(10);
        String version=music.updater==null?null:music.updater.ready();
        if (version!=null) {
            int box=dp(48);
            end-=box;
            rect(g,left,end,inner,box,dp(10),0xFF1C2B27);
            icon(g,"update",left+dp(20),end+box/2,16,ACCENT);
            label(g,"Versi "+version+" siap",left+dp(38),end+dp(17),inner-dp(44),SMALL,TEXT);
            label(g,"Buka ulang game",left+dp(38),end+dp(33),inner-dp(44),SMALL,SUB);
            end-=dp(8);
        }
        label(g,"Playlist kamu",left+dp(12),top,inner-dp(40),SMALL,FAINT);
        iconButton(g,"plus",left+inner-dp(14),top,14,SUB,()->{
            go(PLAYLIST);
            creating=true;
            query.setValue("");
            fieldState();
        });
        top+=dp(18);
        var names=new ArrayList<>(music.library.playlists.keySet());
        int row=dp(32), fits=Math.max(1,(end-top)/row);
        boolean more=names.size()>fits && fits>1;
        if (more) fits--;
        int last=Math.max(0,names.size()-fits);
        if (!selected.equals(revealed)) {
            // Bring a newly opened playlist into view once, then leave scrolling to the user.
            int at=names.indexOf(selected);
            firstList=Math.clamp(firstList,Math.max(0,at-fits+1),Math.max(0,at));
            revealed=selected;
        }
        int first=firstList=Math.clamp(firstList,0,last), shown=fits;
        if (more) {
            int by=top+fits*row;
            boolean hover=over(left,by,inner,row), atEnd=first==last;
            label(g,atEnd?"Kembali ke atas":(names.size()-first-fits)+" lainnya",left+dp(12),by+row/2,inner-dp(20),SMALL,hover?TEXT:FAINT);
            hit(left,by,inner,row,()->firstList=atEnd?0:first+shown);
        }
        for (int i=first;i<Math.min(names.size(),first+fits);i++) {
            String name=names.get(i);
            int by=top+(i-first)*row;
            boolean active=page==PLAYLIST && !creating && name.equals(selected), hover=over(left,by,inner,row);
            label(g,name,left+dp(12),by+row/2,inner-dp(20),BODY,active||hover?TEXT:SUB);
            hit(left,by,inner,row,()->open(name));
        }
    }

    // Player bar -------------------------------------------------------------

    private int volumeWidth() { return dp(w<dp(800)?62:88); }
    private int volumeLeft() { return x+w-dp(24)-volumeWidth(); }

    private void player(GuiGraphicsExtractor g) {
        Audio audio=music.audio;
        boolean busy=audio.playing || audio.buffering;
        Track pc=busy ? null : music.lyricsHud.playing();
        QueueItem song=pc==null ? music.current() : null;
        int top=y+h-bar, mid=top+bar/2, cover=dp(48), left=x+dp(18);
        int centre=x+w/2, half=Math.min(dp(190),w/2-dp(w<dp(800)?200:236));

        Covers.draw(g,pc!=null?pc.cover:song==null?null:song.videoId(),left,mid-cover/2,cover,dp(7));
        int tx=left+cover+dp(12), space=centre-half-dp(18)-tx, room=space-(song==null?0:dp(32));
        String sub=song==null?"Pilih lagu untuk mulai":audio.buffering&&!audio.paused?"Menghubungkan…":song.artist();
        if (pc!=null) {
            label(g,pc.title,tx,mid-dp(9),space,STRONG,TEXT);
            label(g,pc.artist.isBlank() || music.media.app().isEmpty() ? pc.artist+music.media.app() : pc.artist+" · "+music.media.app(),tx,mid+dp(10),space,SMALL,SUB);
            hit(left,mid-cover/2,cover+dp(12)+space,cover,()->go(LYRICS));
        } else {
            boolean detail=song!=null && audio.playing && !audio.formatInfo.isBlank();
            boolean flac=detail && !audio.flacInfo.isBlank();
            label(g,song==null?"Belum ada lagu":song.title(),tx,mid-dp(detail?17:9),room,STRONG,song==null?SUB:TEXT);
            label(g,sub,tx,mid+dp(detail?1:10),room,SMALL,song==null?FAINT:SUB);
            if (detail) {
                String badge=flac ? "LOSSLESS · "+audio.flacInfo : audio.formatInfo;
                if (flac && Ui.width(badge,TINY)>room)
                    badge=audio.flacInfo.contains("→") ? "FLAC · 24 → 16-bit" : "LOSSLESS · FLAC";
                label(g,badge,tx,mid+dp(18),room,TINY,flac?ACCENT:FAINT);
                if (over(tx,mid+dp(10),room,dp(17))) {
                    music.notice=audio.formatInfo;
                    music.noticeUntil=System.currentTimeMillis()+450;
                }
            }
        }
        if (song!=null) {
            hit(left,mid-cover/2,cover+dp(12)+room,cover,()->go(LYRICS));
            boolean saved=playlist().contains(song);
            iconButton(g,saved?"check":"plus",tx+room+dp(16),mid,16,saved?ACCENT:SUB,()->toggle(song));
        }

        boolean shared=music.inZone();
        int row=mid-dp(11), step=dp(46), disc=dp(34);
        iconButton(g,"prev",centre-step,row,17,SUB,pc!=null?()->music.media.send("prev"):shared||song==null?null:()->music.command("prev"));
        iconButton(g,"next",centre+step,row,17,SUB,pc!=null?()->music.media.send("next"):shared||song==null?null:()->music.command("next"));
        boolean hover=over(centre-disc/2,row-disc/2,disc,disc);
        rect(g,centre-disc/2,row-disc/2,disc,disc,disc/2,hover?0xFFFFFFFF:TEXT);
        icon(g,busy&&!audio.paused || pc!=null&&!pc.clock.paused()?"pause":"play",centre,row,17,INK);
        hit(centre-disc/2,row-disc/2,disc,disc,this::playPause);

        int line=mid+dp(22), times=dp(40);
        int x0=centre-half+times, bw=2*(half-times), thick=Math.max(3,dp(4)), reach=dp(10);
        long length=pc!=null?pc.durationMs:song==null||song.live()?0:song.durationSec()*1000L;
        Track active=music.lyricsHud.playing();
        long at=seeking>=0 ? seeking : pc!=null ? pc.elapsed() :
            music.lyricsHud.internal(active) ? active.elapsed() : audio.elapsedMs();
        String done=LyricsHud.formatTime(at/1000);
        String total=pc!=null?LyricsHud.formatTime(pc.durationMs/1000):song==null?"0:00":song.live()?"LIVE":LyricsHud.formatTime(song.durationSec());
        Ui.live(g,done,centre-half,middle(line,SMALL),SMALL,seeking>=0?TEXT:FAINT);
        text(g,total,centre+half-Ui.width(total,SMALL),middle(line,SMALL),SMALL,FAINT);
        int played=song!=null && song.live() ? bw : length<=0 ? 0 : (int)Math.clamp(bw*at/length,0L,(long)bw);
        rect(g,x0,line-thick/2,bw,thick,thick/2,0xFF33363D);
        if (played>=thick) rect(g,x0,line-thick/2,played,thick,thick/2,TEXT);
        if (length>0 && (pc!=null || music.canSeek())) {
            if (seeking>=0 || over(x0-reach,line-reach,bw+2*reach,2*reach)) {
                int knob=dp(12);
                rect(g,x0+played-knob/2,line-knob/2,knob,knob,knob/2,TEXT);
            }
            hit(x0-reach,line-reach,bw+2*reach,2*reach,()->held=new Slide(x0,bw,0,(int)length,1,ms->seeking=ms,()->{
                // The song may have ended in the meantime.
                if (pc!=null) { if (pc==music.media.track()) music.media.seek(seeking); }
                else if (song.equals(music.current())) music.seek(seeking);
                seeking=-1;
            }));
        } else if (length>0 && (shared || music.global()))
            hit(x0-reach,line-reach,bw+2*reach,2*reach,()->music.msg("Lagu ini diputar bareng, jadi posisinya mengikuti server."));

        int vx=volumeLeft(), vw=volumeWidth(), size=17;
        if (song!=null && music.ownQueue() && busy && !shared && !music.global()) {
            int zoneWidth=dp(42)+Math.round(Ui.width("Jadikan Zona",SMALL)), bh=dp(28);
            boolean compact=centre+dp(78)+zoneWidth>vx-dp(108);
            int bx=compact?x+w-dp(24)-zoneWidth:centre+dp(78), by=compact?mid-dp(32):row-bh/2;
            boolean hot=over(bx,by,zoneWidth,bh);
            rect(g,bx,by,zoneWidth,bh,bh/2,hot?0xFF244D42:0xFF19332D);
            icon(g,"pin",bx+dp(15),by+bh/2,14,ACCENT);
            text(g,"Jadikan Zona",bx+dp(28),middle(by+bh/2,SMALL),SMALL,ACCENT);
            hit(bx,by,zoneWidth,bh,this::openQuick);
            if (compact) mid+=dp(15);
        }
        iconButton(g,"queue",vx-dp(86),mid,size,page==QUEUE?ACCENT:SUB,()->go(page==QUEUE?HOME:QUEUE));
        iconButton(g,"stop",vx-dp(54),mid,size,SUB,busy?()->music.command("stop"):null);
        iconButton(g,audio.muted||audio.volume==0?"mute":"volume",vx-dp(20),mid,size,SUB,()->audio.muted=!audio.muted);
        int filled=audio.muted?0:Math.round(vw*audio.volume/100f), track=Math.max(3,dp(4));
        rect(g,vx,mid-track/2,vw,track,track/2,0xFF33363D);
        if (filled>=track) rect(g,vx,mid-track/2,filled,track,track/2,TEXT);
        if (held!=null && held.x==vx || over(vx-dp(6),mid-dp(14),vw+dp(12),dp(28))) {
            int knob=dp(12);
            rect(g,vx+filled-knob/2,mid-knob/2,knob,knob,knob/2,TEXT);
        }
        hit(vx-dp(6),mid-dp(14),vw+dp(12),dp(28),()->slide(vx,vw,0,100,1,this::volume));
    }

    // Pages ------------------------------------------------------------------

    private void title(GuiGraphicsExtractor g,String text,String note) {
        String shown=fit(text,TITLE,cw-dp(180));
        int baseline=y+dp(50);
        text(g,shown,cx,baseline,TITLE,TEXT);
        if (note!=null) text(g,note,cx+Ui.width(shown,TITLE)+dp(12),baseline,SMALL,FAINT);
    }
    /** Starts the scrolling part of a page and returns the y of its first pixel. */
    int view(GuiGraphicsExtractor g,int top) {
        clipTop=top;
        g.enableScissor(x+side+1,top,x+w,cy+ch);
        return top-Math.round(scroll);
    }
    void close(GuiGraphicsExtractor g,int end) {
        g.disableScissor();
        int seen=clipBottom-clipTop, all=end+Math.round(scroll)-clipTop+dp(18);
        limit=Math.max(0,all-seen);
        wanted=Math.min(wanted,limit);
        if (limit>0) {
            int track=seen-dp(16), thumb=Math.max(dp(28),track*seen/all);
            rect(g,x+w-dp(9),clipTop+dp(8)+Math.round((track-thumb)*Math.min(1,scroll/limit)),dp(4),thumb,dp(2),0xFF33363D);
        }
        clipTop=cy;
    }
    void section(GuiGraphicsExtractor g,String text,int top) { text(g,text,cx,top+dp(16),HEADING,TEXT); }

    private int chips(GuiGraphicsExtractor g,int top) {
        int px=cx, box=dp(32), gap=dp(8);
        for (String[] item:EXPLORE) {
            int cell=buttonWidth(item[0]);
            if (px+cell>cx+cw) { px=cx; top+=box+gap; }
            boolean hover=over(px,top,cell,box);
            rect(g,px,top,cell,box,box/2,hover?0xFF2D3036:RAISED);
            centred(g,item[0],px,top+box/2,cell,BODY,hover?TEXT:0xFFC9CDD4);
            hit(px,top,cell,box,()->find(item[1]));
            px+=cell+gap;
        }
        return top+box;
    }

    private void home(GuiGraphicsExtractor g) {
        title(g,"Beranda",null);
        button(g,"Musikku",cx+cw-buttonWidth("Musikku"),y+dp(26),false,()->go(STATS));
        int top=view(g,y+dp(72)), gap=dp(12);
        String[][] tiles={{"shuffle","Mix kamu"},{"clock","Putar lagi"},{"heart","Favorit"},{"pin",music.inZone()?music.zoneName():"Zona"}};
        Runnable[] actions={this::mix,this::replay,()->open("Favorit"),this::zone};
        int cell=(cw-3*gap)/4, box=dp(54);
        for (int i=0;i<4;i++) {
            int px=cx+i*(cell+gap);
            boolean hover=over(px,top,cell,box);
            rect(g,px,top,cell,box,dp(10),hover?HOVER:RAISED);
            icon(g,tiles[i][0],px+dp(24),top+box/2,18,i==3&&music.inZone()?ACCENT:SUB);
            label(g,tiles[i][1],px+dp(44),top+box/2,cell-dp(54),STRONG,TEXT);
            hit(px,top,cell,box,actions[i]);
        }
        top+=box+dp(26);
        section(g,"Baru diputar",top);
        top+=dp(34);
        var recent=music.library.recent;
        if (recent.isEmpty()) {
            label(g,"Lagu yang kamu putar akan muncul di sini.",cx,top+dp(14),cw,BODY,SUB);
            top+=dp(36);
        } else {
            int columns=Math.max(3,Math.min(5,cw/dp(118)));
            int between=dp(16), cover=(cw-between*(columns-1))/columns, row=cover+dp(58);
            int count=Math.min(recent.size(),columns*2);
            for (int i=0;i<count;i++) {
                QueueItem item=recent.get(i);
                int px=cx+(i%columns)*(cover+between), py=top+(i/columns)*row;
                if (py>clipBottom || py+row<clipTop) continue;
                boolean hover=over(px,py,cover,row-dp(12)), playing=item.equals(music.current());
                Covers.draw(g,item.videoId(),px,py,cover,dp(10));
                if (hover) {
                    int disc=dp(38), dx=px+cover-disc-dp(8), dy=py+cover-disc-dp(8);
                    rect(g,dx,dy,disc,disc,disc/2,TEXT);
                    icon(g,"play",dx+disc/2,dy+disc/2,17,INK);
                }
                label(g,item.title(),px,py+cover+dp(16),cover,STRONG,playing?ACCENT:TEXT);
                label(g,item.artist(),px,py+cover+dp(34),cover,SMALL,SUB);
                hit(px,py,cover,row-dp(12),()->music.choose(item,recent));
            }
            top+=row*((count+columns-1)/columns);
        }
        top+=dp(10);
        section(g,"Jelajahi",top);
        close(g,chips(g,top+dp(34)));
    }

    /** Search box and playlist name box. */
    private void field(GuiGraphicsExtractor g,int fx,int fy,int fw,String symbol,String hint) {
        field(g,query,fx,fy,fw,symbol,hint);
    }
    private void field(GuiGraphicsExtractor g,EditBox query,int fx,int fy,int fw,String symbol,String hint) {
        int box=dp(42), inner=fx+dp(42), room=fw-dp(56);
        rect(g,fx,fy,fw,box,dp(10),RAISED);
        icon(g,symbol,fx+dp(22),fy+box/2,17,SUB);
        String value=query.getValue();
        int cursor=Math.clamp(query.getCursorPosition(),0,value.length()), baseline=middle(fy+box/2,BODY);
        float caret=Ui.width(value.substring(0,cursor),BODY), shift=Math.max(0,caret-room+dp(4));
        g.enableScissor(inner-1,fy,inner+room+1,fy+box);
        try {
            String marked=query.getHighlighted();
            if (!marked.isEmpty()) {
                int from=value.startsWith(marked,cursor) ? cursor : cursor-marked.length();
                float start=Ui.width(value.substring(0,from),BODY);
                g.fill(Math.round(inner+start-shift),fy+dp(11),Math.round(inner+start+Ui.width(marked,BODY)-shift),fy+box-dp(11),0xFF3A5F55);
            }
            if (value.isEmpty()) text(g,hint,inner+dp(4),baseline,BODY,FAINT);
            else Ui.live(g,value,inner-shift,baseline,BODY,TEXT);
            if (System.currentTimeMillis()/530%2==0) {
                int at=Math.round(inner+caret-shift);
                g.fill(at,fy+dp(12),at+Math.max(1,dp(1.3f)),fy+box-dp(12),TEXT);
            }
        } finally { g.disableScissor(); }
        hit(fx,fy,fw,box,()->{
            setFocused(query);
            int at=0;
            while (at<value.length() && inner-shift+(Ui.width(value.substring(0,at),BODY)+Ui.width(value.substring(0,at+1),BODY))/2<mx) at++;
            query.moveCursorTo(at,false);
        });
    }

    private void search(GuiGraphicsExtractor g) {
        field(g,cx,y+dp(22),cw,"search","Cari judul lagu atau artis");
        if (results.isEmpty()) {
            int top=view(g,y+dp(78));
            if (term.isEmpty()) {
                section(g,"Jelajahi",top+dp(2));
                close(g,chips(g,top+dp(38)));
            } else {
                label(g,message,cx,top+dp(20),cw,BODY,SUB);
                close(g,top);
            }
            return;
        }
        int info=y+dp(82);
        label(g,term.isEmpty()?"Lagu zona":results.size()+" lagu",cx,info,cw/2,SMALL,FAINT);
        if (music.library.playlists.size()>1) {
            String target=fit("Simpan ke "+selected,SMALL,cw/2-dp(20));
            int tw=Math.round(Ui.width(target,SMALL))+dp(20), tx=cx+cw-tw;
            boolean hover=over(tx,info-dp(12),tw,dp(24));
            label(g,target,tx,info,tw,SMALL,hover?TEXT:SUB);
            icon(g,"down",cx+cw-dp(7),info,12,hover?TEXT:SUB);
            hit(tx,info-dp(12),tw,dp(24),this::cycle);
        }
        rows(g,results,y+dp(98),i->music.choose(results.get(i),results),false);
    }

    private void library(GuiGraphicsExtractor g) {
        if (creating) {
            String input=query.getValue().strip();
            String action=input.contains("://") || input.startsWith("spotify:")?"Impor":"Buat";
            int save=buttonWidth(action), cancel=buttonWidth("Batal");
            field(g,cx,y+dp(22),cw-save-cancel-dp(20),"library","Nama atau tautan playlist");
            button(g,action,cx+cw-save-cancel-dp(8),y+dp(26),true,this::submit);
            label(g,music.importStatus.isEmpty()?"Tempel link publik Spotify atau YouTube Music (maks. 100 lagu).":music.importStatus,cx,y+dp(87),cw,SMALL,SUB);
            button(g,music.importStatus.isEmpty()?"Batal":"Tutup",cx+cw-cancel,y+dp(26),false,()->go(PLAYLIST));
            return;
        }
        List<QueueItem> songs=playlist();
        title(g,selected,music.playlistInfo(songs));
        if (songs.isEmpty()) {
            label(g,"Playlist ini masih kosong. Tekan + di samping lagu untuk menyimpannya.",cx,y+dp(92),cw,BODY,SUB);
            button(g,"Cari lagu",cx,y+dp(114),true,()->go(SEARCH));
            return;
        }
        button(g,"Putar",cx+cw-buttonWidth("Putar"),y+dp(26),true,()->music.playList(songs,0));
        rows(g,songs,y+dp(76),i->music.playList(songs,i),false);
    }

    private void queue(GuiGraphicsExtractor g) {
        List<QueueItem> songs=music.current()==null?List.of():music.playOrder();
        String where=music.inZone()?"Zona "+music.zoneName():music.global()?"Party":"Antrean kamu";
        title(g,"Antrean",songs.isEmpty()?null:where+" · "+songs.size()+" lagu");
        if (songs.isEmpty()) {
            label(g,"Belum ada lagu di antrean.",cx,y+dp(92),cw,BODY,SUB);
            return;
        }
        rows(g,songs,y+dp(76),music.ownQueue()?i->{ if (i>0) music.jump(i); }:null,true);
    }

    private void rows(GuiGraphicsExtractor g,List<QueueItem> songs,int from,java.util.function.IntConsumer play,boolean numbered) {
        int top=view(g,from), row=dp(54), cover=dp(40), pad=dp(8);
        var saved=playlist();
        for (int i=0;i<songs.size();i++) {
            int at=i, by=top+i*row, mid=by+row/2;
            if (by>clipBottom || by+row<clipTop) continue;
            QueueItem song=songs.get(i);
            boolean hover=over(cx-pad,by,cw+2*pad,row), playing=numbered?i==0:song.equals(music.current());
            if (hover) rect(g,cx-pad,by+1,cw+2*pad,row-2,dp(10),RAISED);
            if (play!=null) hit(cx-pad,by,cw+2*pad,row,()->play.accept(at));
            int left=cx;
            if (numbered) {
                if (playing) icon(g,music.audio.paused?"pause":"play",left+dp(9),mid,13,ACCENT);
                else centred(g,Integer.toString(i),left,mid,dp(18),SMALL,FAINT);
                left+=dp(30);
            }
            Covers.draw(g,song.videoId(),left,mid-cover/2,cover,dp(6));
            int tx=left+cover+dp(14), end=cx+cw;
            boolean kept=saved.contains(song);
            iconButton(g,kept?"check":"plus",end-dp(12),mid,16,kept?ACCENT:SUB,()->toggle(song));
            String time=song.pending()?music.matchStatus(song):song.live()?"LIVE":song.duration()==null?"":song.duration();
            float tw=Ui.width(time,SMALL);
            text(g,time,end-dp(40)-tw,middle(mid,SMALL),SMALL,FAINT);
            int room=end-dp(56)-dp(40)-tx;
            label(g,song.title(),tx,mid-dp(9),room,STRONG,playing?ACCENT:TEXT);
            label(g,(song.muzo()?"Muzo · ":"")+song.artist(),tx,mid+dp(10),room,SMALL,SUB);
        }
        close(g,top+songs.size()*row);
    }

    private void lyrics(GuiGraphicsExtractor g) {
        Track song=music.lyricsHud.playing();
        if (song==null) {
            title(g,"Lirik",null);
            label(g,"Putar lagu untuk melihat liriknya di sini.",cx,y+dp(92),cw,BODY,SUB);
            return;
        }
        int left=cx, room=cw, foot=y+h-bar-dp(28);
        if (cw>=dp(560)) {
            int cover=dp(220), top=y+(ch-cover-dp(64))/2;
            Covers.draw(g,song.cover,cx,top,cover,dp(14));
            label(g,song.title,cx,top+cover+dp(24),cover,HEADING,TEXT);
            label(g,song.artist,cx,top+cover+dp(46),cover,BODY,SUB);
            if (music.audio.playing && music.current()!=null && song.key.equals(music.current().videoId()) && !music.audio.formatInfo.isBlank()) {
                boolean lossless=!music.audio.flacInfo.isBlank();
                label(g,lossless?"LOSSLESS · "+music.audio.flacInfo:music.audio.formatInfo,cx,top+cover+dp(68),cover,SMALL,lossless?ACCENT:SUB);
            }
            left+=cover+dp(40);
            room-=cover+dp(40);
        }
        int top=y+dp(16), heart=dp(30);
        if (music.zoneSong(song)) {
            String mode=music.sharing(song)?"Host · Perubahan dibagikan":music.followsZoneLyrics()?"Mengikuti zona":"Lirik pribadi";
            int mid=top+dp(12);
            String action=music.followsZoneLyrics()?"Pakai pribadi":"Ikuti zona";
            int width=Math.round(Ui.width(action,SMALL));
            label(g,mode,left,mid,room-width-dp(18),SMALL,ACCENT);
            link(g,action,left+room-width,mid,()->music.followZoneLyrics(!music.followsZoneLyrics()));
            top+=dp(32);
        }
        int tall=foot-dp(24)-top;
        LyricsView view=music.lyricsHud.page;
        if (song.lines.isEmpty()) label(g,song.loading?"Mencari lirik…":missing(song),left,top+tall/2,room,BODY,SUB);
        else {
            view.draw(g,song,song.now(music.lyricsHud.offsetMs),left,top,room-heart,tall,LyricsView.Paint.page(new Face(true,24)));
            for (var seen:List.copyOf(view.seen)) {
                String line=song.lines.get(seen.index()).text();
                if (Track.rest(song.lines.get(seen.index()))) continue;
                int high=seen.bottom()-seen.top();
                if (song.synced) hit(left,seen.top(),room-heart,high,()->align(song,seen.index()));
                boolean kept=music.kept(song,line);
                if (kept || over(left,seen.top(),room,high))
                    iconButton(g,"heart",left+room-heart/2,seen.top()+high/2,15,kept?ACCENT:SUB,()->music.keep(song,line));
            }
        }
        boolean own=music.pasted(song);
        int at=left;
        boolean publish=music.sharing(song) && !own;
        boolean confirm=publish && confirmPaste==song && System.nanoTime()<confirmUntil;
        String paste=own?"Otomatis":confirm?"Ya, bagikan":publish?"Tempel ke zona":"Tempel lirik";
        if (!song.live) {
            // The name of the source gives way when the other links need the room.
            int others=Math.round(Ui.width("Lirik lain",SMALL)+Ui.width(paste,SMALL))+dp(16*3+130);
            var picked=music.picked(song);
            String from=fit(!song.source.isEmpty()?song.source:picked!=null && !own?picked.label:"Sumber",SMALL,Math.max(dp(44),room-others-dp(16)));
            int tw=Math.round(Ui.width(from,SMALL)), wide=tw+dp(16);
            boolean hover=over(at-dp(6),foot-dp(13),wide+dp(10),dp(26));
            text(g,from,at,middle(foot,SMALL),SMALL,hover?TEXT:ACCENT);
            icon(g,"down",at+tw+dp(10),foot,11,hover?TEXT:ACCENT);
            hit(at-dp(6),foot-dp(13),wide+dp(10),dp(26),()->go(SONG_SOURCE));
            at+=wide+dp(16);
        }
        at+=link(g,"Lirik lain",at,foot,()->music.otherLyrics(song))+dp(16);
        link(g,paste,at,foot,()->{
            if (publish && (!confirm || System.nanoTime()>=confirmUntil)) {
                confirmPaste=song;
                confirmUntil=System.nanoTime()+6_000_000_000L;
                music.msg("Isi clipboard akan dibagikan lewat server zona. Klik lagi untuk menyetujui.");
                return;
            }
            if (song!=music.lyricsHud.playing() || publish!=(music.sharing(song) && !music.pasted(song))) return;
            confirmPaste=null;
            music.pasteLyrics(song,own?null:minecraft.keyboardHandler.getClipboard());
        });
        offset(g,left+room,foot,music.shownOffset(song),ms->music.shiftSong(song,ms));
    }
    private String missing(Track song) {
        var picked=music.picked(song);
        return picked!=null ? picked.label+" tidak punya lirik lagu ini. Pilih sumber lain di bawah."
            : "Lirik tidak ditemukan. Coba Lirik lain atau tempel sendiri.";
    }

    // Sources of lyrics ------------------------------------------------------

    /** The song is looked up again once the listener is done with the list, not after every click. */
    private void useSources() {
        lifted=null;
        if (!resorted) return;
        resorted=false;
        music.savePreferences();
        music.sourcesChanged();
    }
    private void sources(GuiGraphicsExtractor g) {
        var choice=music.sources;
        title(g,"Sumber lirik",null);
        if (!choice.standard()) button(g,"Kembalikan bawaan",cx+cw-buttonWidth("Kembalikan bawaan"),y+dp(26),false,()->{ choice.reset(); resorted=true; });
        int top=view(g,y+dp(72)), row=dp(50), pad=dp(8), side=dp(60);
        top=toggle(g,top,"Utamakan lirik per kata","Lirik per baris baru dipakai jika tidak ada sumber yang tahu waktu tiap kata",choice.wordsFirst,()->{
            choice.wordsFirst=!choice.wordsFirst;
            resorted=true;
        });
        label(g,"Dicoba dari atas ke bawah. Seret untuk mengubah urutan.",cx,top+dp(18),cw,SMALL,FAINT);
        top+=dp(36);
        if (lifted!=null) {
            int edge=dp(36);
            // Only once it is dragged that way: a row can be picked up close to the edge.
            if (my<Math.min(clipTop+edge,liftedAt-pad)) wanted=Math.max(0,wanted-lapse*dp(420));
            else if (my>Math.max(clipBottom-edge,liftedAt+pad)) wanted=Math.min(limit,wanted+lapse*dp(420));
            resorted|=choice.place(lifted,Math.floorDiv(my-top,row));
        }
        var order=choice.order();
        for (int i=0;i<order.size();i++) {
            var source=order.get(i);
            int by=top+i*row, mid=by+row/2;
            boolean on=choice.on(source), up=source==lifted, hover=lifted==null && over(cx-pad,by,cw+2*pad,row);
            if (up || hover) rect(g,cx-pad,by+1,cw+2*pad,row-2,dp(10),up?HOVER:RAISED);
            icon(g,"grip",cx+dp(9),mid,15,up || hover?TEXT:FAINT);
            label(g,source.label,cx+dp(34),mid-dp(9),cw-dp(34)-side,STRONG,on?TEXT:SUB);
            label(g,source.note,cx+dp(34),mid+dp(10),cw-dp(34)-side,SMALL,on?SUB:FAINT);
            knob(g,mid,on);
            hit(cx-pad,by,cw+pad-side,row,()->{ lifted=source; liftedAt=my; });
            hit(cx+cw-side,by,side+pad,row,()->{
                if (choice.toggle(source)) resorted=true;
                else music.msg("Minimal satu sumber harus aktif.");
            });
        }
        close(g,top+order.size()*row);
    }
    /** One source for the song that plays, with what each of them has. */
    private void songSource(GuiGraphicsExtractor g) {
        Track song=music.lyricsHud.playing();
        if (song==null || song.live) { go(LYRICS); return; }
        if (!song.key.equals(checked)) {
            checked=song.key;
            kinds=null;
            music.check(song,all->{ if (song.key.equals(checked)) kinds=all==null ? Map.of() : all; });
        }
        title(g,music.sharing(song)?"Sumber lirik zona":"Pilih sumber",null);
        int back=buttonWidth("Kembali");
        button(g,"Kembali",cx+cw-back,y+dp(26),false,()->go(LYRICS));
        button(g,"Atur urutan",cx+cw-back-dp(8)-buttonWidth("Atur urutan"),y+dp(26),false,()->go(SOURCES));
        label(g,"Untuk "+song.title+(song.artist.isBlank()?"":" · "+song.artist),cx,y+dp(78),cw,SMALL,SUB);
        int top=view(g,y+dp(94)), row=dp(42), pad=dp(8);
        var picked=music.pasted(song) ? null : music.picked(song);
        boolean own=music.pasted(song);
        for (int i=-1;i<LyricSource.values().length;i++) {
            var source=i<0 ? null : LyricSource.values()[i];
            int by=top+(i+1)*row, mid=by+row/2;
            String kind=source==null || kinds==null ? "" : kinds.getOrDefault(source.id,"");
            boolean none=kind.equals("none"), chosen=!own && picked==source, hover=!none && over(cx-pad,by,cw+2*pad,row);
            if (hover) rect(g,cx-pad,by+1,cw+2*pad,row-2,dp(10),RAISED);
            String has=source==null ? own?"Mengganti lirik yang kamu tempel":song.source.isEmpty()||picked!=null?"Ikuti urutan sumber":"Sekarang memakai "+song.source
                : kinds==null ? "Memeriksa…" : switch (kind) {
                    case "word" -> "Per kata"; case "line" -> "Per baris"; case "plain" -> "Tanpa waktu"; case "none" -> "Tidak ada"; default -> "";
                };
            float tw=Ui.width(has,SMALL);
            text(g,has,cx+cw-dp(30)-tw,middle(mid,SMALL),SMALL,none?FAINT:kind.equals("word")?ACCENT:SUB);
            label(g,source==null?"Otomatis":source.label,cx,mid,cw-dp(46)-Math.round(tw),STRONG,none?FAINT:chosen?ACCENT:TEXT);
            if (chosen) icon(g,"check",cx+cw-dp(9),mid,16,ACCENT);
            if (!none) hit(cx-pad,by,cw+2*pad,row,()->{ music.pick(song,source); go(LYRICS); });
        }
        close(g,top+(LyricSource.values().length+1)*row);
    }
    /** Moves the lyrics of this song so that the clicked line starts now. */
    private void align(Track song,int line) {
        long ms=song.lines.get(line).timeMs()-song.elapsed()-music.lyricsHud.offsetMs;
        music.shiftSong(song,ms);
        if (!music.sharing(song)) music.msg("Waktu lirik lagu ini "+(ms>0?"+":"")+ms+" ms");
    }
    private int link(GuiGraphicsExtractor g,String text,int at,int mid,Runnable action) {
        int tw=Math.round(Ui.width(text,SMALL));
        text(g,text,at,middle(mid,SMALL),SMALL,over(at-dp(6),mid-dp(13),tw+dp(12),dp(26))?TEXT:SUB);
        hit(at-dp(6),mid-dp(13),tw+dp(12),dp(26),action);
        return tw;
    }
    /** Lyric timing, aligned to its right edge. */
    private void offset(GuiGraphicsExtractor g,int right,int mid,long ms,java.util.function.LongConsumer set) {
        String value=(ms>0?"+":"")+ms+" ms";
        int box=dp(70);
        iconButton(g,"plus",right-dp(13),mid,14,SUB,()->set.accept(ms+50));
        boolean hover=ms!=0 && over(right-dp(30)-box,mid-dp(13),box,dp(26));
        centred(g,hover?"Reset":value,right-dp(30)-box,mid,box,SMALL,hover?TEXT:SUB);
        if (ms!=0) hit(right-dp(30)-box,mid-dp(13),box,dp(26),()->set.accept(0));
        iconButton(g,"minus",right-dp(47)-box,mid,14,SUB,()->set.accept(ms-50));
    }
    private void shift(long ms) { music.command("lyrics offset "+Math.clamp(ms,-99999L,99999L)); }

    /** What the listener heard and saved. */
    private void stats(GuiGraphicsExtractor g) {
        title(g,"Musikku",null);
        var plays=new ArrayList<>(music.library.plays.entrySet());
        plays.sort((a,b)->b.getValue().count!=a.getValue().count ? b.getValue().count-a.getValue().count : Long.compare(b.getValue().ms,a.getValue().ms));
        long ms=0, count=0;
        for (var play:plays) { ms+=play.getValue().ms; count+=play.getValue().count; }
        int top=view(g,y+dp(72)), gap=dp(12), cell=(cw-2*gap)/3, box=dp(70);
        String[][] facts={{ms<3600_000?ms/60000+" menit":String.format(java.util.Locale.ROOT,"%.1f jam",ms/3600000.),"Waktu mendengar"},
            {Long.toString(count),"Kali diputar"},{Integer.toString(plays.size()),"Lagu berbeda"}};
        for (int i=0;i<3;i++) {
            int px=cx+i*(cell+gap);
            rect(g,px,top,cell,box,dp(10),RAISED);
            label(g,facts[i][0],px+dp(16),top+dp(26),cell-dp(24),HEADING,TEXT);
            label(g,facts[i][1],px+dp(16),top+dp(48),cell-dp(24),SMALL,SUB);
        }
        top+=box+dp(24);
        section(g,"Paling sering diputar",top);
        top+=dp(34);
        if (plays.isEmpty()) { label(g,"Belum ada. Lagu dihitung setelah didengar 15 detik.",cx,top+dp(12),cw,BODY,SUB); top+=dp(36); }
        int row=dp(48), cover=dp(36);
        for (int i=0;i<Math.min(10,plays.size());i++) {
            var play=plays.get(i).getValue();
            int mid=top+row/2;
            centred(g,Integer.toString(i+1),cx,mid,dp(20),SMALL,FAINT);
            Covers.draw(g,play.video,cx+dp(30),mid-cover/2,cover,dp(6));
            label(g,play.title,cx+dp(80),mid-dp(9),cw-dp(150),STRONG,TEXT);
            label(g,play.artist,cx+dp(80),mid+dp(10),cw-dp(150),SMALL,SUB);
            String times=play.count+"x";
            text(g,times,cx+cw-Ui.width(times,SMALL),middle(mid,SMALL),SMALL,SUB);
            if (plays.get(i).getKey().matches("[A-Za-z0-9_-]{11}")) {
                var item=new QueueItem(play.title,play.artist,null,plays.get(i).getKey(),"",0,false);
                if (over(cx,top,cw,row)) icon(g,"play",cx+dp(30)+cover/2,mid,16,TEXT);
                hit(cx,top,cw,row,()->music.choose(item,List.of()));
            }
            top+=row;
        }
        top+=dp(20);
        section(g,"Baris yang kamu simpan",top);
        top+=dp(34);
        if (music.library.kept.isEmpty()) { label(g,"Tekan hati di samping baris lirik untuk menyimpannya.",cx,top+dp(12),cw,BODY,SUB); top+=dp(36); }
        for (var line:List.copyOf(music.library.kept)) {
            int mid=top+dp(27);
            if (top<clipBottom && top+dp(54)>clipTop) {
                label(g,line.text(),cx,mid-dp(9),cw-dp(40),STRONG,TEXT);
                label(g,line.artist().isBlank()?line.title():line.title()+" · "+line.artist(),cx,mid+dp(10),cw-dp(40),SMALL,SUB);
                iconButton(g,"close",cx+cw-dp(12),mid,13,SUB,()->{ music.library.kept.remove(line); music.saveLibrary(); });
            }
            top+=dp(54);
        }
        close(g,top);
    }

    private int setting(GuiGraphicsExtractor g,int top,String name,String note,int controls) {
        int mid=top+dp(27);
        label(g,name,cx,mid-dp(9),cw-controls,STRONG,TEXT);
        label(g,note,cx,mid+dp(10),cw-controls,SMALL,SUB);
        return mid;
    }
    int toggle(GuiGraphicsExtractor g,int top,String name,String note,boolean on,Runnable action) {
        knob(g,setting(g,top,name,note,dp(70)),on);
        hit(cx,top,cw,dp(54),action);
        return top+dp(54);
    }
    /** The switch at the right edge. */
    void knob(GuiGraphicsExtractor g,int mid,boolean on) {
        int tw=dp(38), th=dp(22), tx=cx+cw-tw, knob=th-dp(6);
        rect(g,tx,mid-th/2,tw,th,th/2,on?ACCENT:0xFF3A3D44);
        rect(g,on?tx+tw-knob-dp(3):tx+dp(3),mid-knob/2,knob,knob,knob/2,on?INK:TEXT);
    }
    private void settings(GuiGraphicsExtractor g) {
        title(g,"Pengaturan",null);
        int top=view(g,y+dp(72));
        section(g,"Mendengarkan",top);
        top+=dp(28);
        if (music.audio.playing && !music.audio.formatInfo.isBlank()) {
            int now=setting(g,top,"Sedang diputar",music.audio.formatInfo,dp(84));
            if (!music.audio.flacInfo.isBlank()) label(g,"LOSSLESS",cx+cw-dp(80),now,dp(80),TINY,ACCENT);
            top+=dp(54);
        }
        int buttonSize=buttonWidth(music.qualityLabel());
        int qualityMid=setting(g,top,"Kualitas audio pribadi",music.qualityDescription(),buttonSize+dp(16));
        button(g,music.qualityLabel(),cx+cw-buttonSize,qualityMid-dp(17),false,music::cycleQuality);
        top+=dp(54);
        top=toggle(g,top,"Ikut party","Putar lagu yang sama dengan seluruh server",music.partyEnabled(),
            ()->music.command(music.partyEnabled()?"party leave":"party join"));
        top=toggle(g,top,"Musik zona","Putar musik saat masuk area tertentu",music.zonesEnabled(),
            ()->music.command(music.zonesEnabled()?"zone leave":"zone join"));
        if (music.hasMix()) {
            boolean host=music.zoneHost();
            top=toggle(g,top,host?"Bagikan perubahan lirik":"Ikuti lirik zona",
                host?"Pilihan sumber dan waktu per lagu berlaku untuk zona":"Matikan untuk menggunakan lirik pribadi",
                music.followsZoneLyrics(),()->music.followZoneLyrics(!music.followsZoneLyrics()));
            int volume=music.zoneVolume(), end=cx+cw;
            int row=setting(g,top,"Volume zona · "+music.zoneName(),
                host?"Volume pribadi setiap pemain tetap berlaku":"Diatur oleh host. Volume pemutar tetap milikmu",dp(132));
            if (host) {
                iconButton(g,"minus",end-dp(108),row,14,SUB,()->music.zoneVolume(Math.max(0,volume-5)));
                iconButton(g,"plus",end-dp(13),row,14,SUB,()->music.zoneVolume(Math.min(100,volume+5)));
            }
            centred(g,volume+"%",end-dp(host?90:60),row,dp(60),SMALL,ACCENT);
            top+=dp(54);
        }
        top=toggle(g,top,"Autoplay","Lanjutkan dengan lagu serupa",music.radioEnabled(),()->music.command("radio"));
        top+=dp(18);
        section(g,"Lirik",top);
        top+=dp(28);
        top=toggle(g,top,"Tampilkan saat bermain","Kartu lagu dan lirik di layar",music.lyricsHud.enabled,()->music.command("lyrics"));
        Style style=music.lyricsHud.looks.style;
        int mid=setting(g,top,"Posisi","Geser kartu dan lirik langsung di layar",dp(170)), bw=buttonWidth("Atur posisi");
        button(g,"Atur posisi",cx+cw-bw,mid-dp(17),false,look::edit);
        top+=dp(54);
        var order=music.sources.order().stream().filter(music.sources::on).toList();
        String names=order.stream().limit(3).map(source->source.label).collect(java.util.stream.Collectors.joining(", "));
        bw=buttonWidth("Atur sumber");
        mid=setting(g,top,"Sumber lirik",order.size()>3?names+", dan "+(order.size()-3)+" lainnya":names,bw+dp(16));
        button(g,"Atur sumber",cx+cw-bw,mid-dp(17),false,()->go(SOURCES));
        top+=dp(54);
        mid=setting(g,top,"Waktu lirik","Untuk semua lagu. Tambah jika lirik terlambat",dp(170));
        offset(g,cx+cw,mid,music.lyricsHud.offsetMs,this::shift);
        top+=dp(54);
        if (Media.AVAILABLE) {
            top+=dp(18);
            section(g,"Musik dari PC",top);
            top+=dp(28);
            String trouble=music.media.trouble;
            top=toggle(g,top,"Baca Spotify, browser, dan aplikasi lain",trouble.isEmpty()?"Judul lagunya dikirim ke server musik untuk mencari lirik":trouble,
                style.useWindowsMedia,()->style.useWindowsMedia=!style.useWindowsMedia);
            if (style.useWindowsMedia) top=toggle(g,top,"Abaikan browser","Video di Chrome, Edge, dan Firefox tidak ikut terbaca",
                style.ignoreBrowsers,()->style.ignoreBrowsers=!style.ignoreBrowsers);
        }
        top+=dp(18);
        section(g,"Lainnya",top);
        top+=dp(28);
        mid=setting(g,top,"Tombol pintas",music.rival?"LyricsPlus memakai tombol yang sama. Ganti tombolnya agar aktif":"Tampilkan, jeda, lagu berikutnya, kartu pos",dp(170));
        bw=buttonWidth("Atur tombol");
        button(g,"Atur tombol",cx+cw-bw,mid-dp(17),false,()->
            minecraft.gui.setScreen(new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(this,minecraft.options)));
        top+=dp(54);
        top=toggle(g,top,"Catat lagu yang didengar","Untuk Musikku, tersimpan di komputermu saja",style.songHistory,()->style.songHistory=!style.songHistory);
        top=toggle(g,top,"Suara klik","Bunyi tombol di panel ini",style.uiSounds,()->style.uiSounds=!style.uiSounds);
        AutoUpdater updater=music.updater;
        if (updater!=null) {
            top+=dp(18);
            section(g,"Pembaruan",top);
            top+=dp(28);
            top=toggle(g,top,"Update otomatis","Unduh versi baru dan pasang setelah game ditutup",updateOn(),()->{
                music.command(updateOn()?"update off":"update on");
                updateChecked=0;
            });
            String ready=updater.ready(), state=ready!=null?"Versi "+ready+" siap, buka ulang Minecraft":updater.busy()?"Memeriksa…":"Versi "+updater.version;
            mid=setting(g,top,"OTW Music",state,dp(170));
            if (ready==null) {
                int check=buttonWidth("Cek update");
                button(g,"Cek update",cx+cw-check,mid-dp(17),false,()->music.command("update"));
            }
            top+=dp(54);
        }
        close(g,top);
    }
    private boolean updateState;
    private long updateChecked;
    /** The setting lives in a file, so it is read at most once a second. */
    private boolean updateOn() {
        long now=System.currentTimeMillis();
        if (now-updateChecked>1000) { updateState=music.updater.enabled(); updateChecked=now; }
        return updateState;
    }
}
