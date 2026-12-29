package otw.music;
import static com.mojang.blaze3d.platform.InputConstants.*;
import java.util.List;
import net.minecraft.client.input.*;
public class PanelTest {
    private static KeyEvent key(int scan,int code,int mods) throws Exception {
        try {
            return KeyEvent.class.getConstructor(int.class,int.class,int.class).newInstance(scan,code,mods);
        } catch(NoSuchMethodException newer) {
            return KeyEvent.class.getConstructor(int.class,int.class,int.class,boolean.class).newInstance(scan,code,mods,false);
        }
    }
    private static java.lang.reflect.Field field(String name) throws Exception {
        var f=MusicPanel.class.getDeclaredField(name); f.setAccessible(true); return f;
    }
    private static java.lang.reflect.Method method(String name,Class<?>... types) throws Exception {
        var m=MusicPanel.class.getDeclaredMethod(name,types); m.setAccessible(true); return m;
    }
    private static MouseButtonEvent mouse(double x,double y,int button) { return new MouseButtonEvent(x,y,new MouseButtonInfo(button,0)); }

    public static void main(String[] args) throws Exception {
        Object seat=new Object();
        assert !LyricsHud.activeMotion(seat,seat,0,0,0,0,0);
        assert !LyricsHud.activeMotion(null,null,0,0,0,0,0);
        assert LyricsHud.activeMotion(null,seat,0,0,0,0,0);
        assert LyricsHud.activeMotion(seat,null,0,0,0,0,0);
        assert LyricsHud.activeMotion(seat,seat,.002,0,0,0,0);
        assert LyricsHud.activeMotion(seat,seat,0,0,0,1,0);
        System.out.println("Stationary seat, mount, dismount, movement and rotation OK");
        var music=new Music();
        music.lyricsHud.looks.style.uiSounds=false; // the stub has no sounds
        var prefs=Music.class.getDeclaredField("preferences");
        prefs.setAccessible(true);
        var settings=java.nio.file.Files.createTempFile("otw-test", ".properties");
        prefs.set(music,settings);
        assert music.qualityLabel().equals("Auto");
        for (String expected:List.of("low","medium","high","lossless","auto")) {
            music.cycleQuality();
            var stored=new java.util.Properties();
            try (var in=java.nio.file.Files.newInputStream(settings)) { stored.load(in); }
            assert expected.equals(stored.getProperty("quality"));
        }
        prefs.set(music,null);
        java.nio.file.Files.delete(settings);
        System.out.println("Per-player audio quality preferences OK");
        var panel=new MusicPanel(music);
        var page=field("page");
        for(int[] size:new int[][]{{427,240},{640,360},{854,480},{1280,800},{1920,1080},{3840,2160}}) {
            panel.width=size[0]; panel.height=size[1];
            panel.init();
            int x=field("x").getInt(panel), y=field("y").getInt(panel), side=field("side").getInt(panel);
            assert x>=0 && y>=0 && x+field("w").getInt(panel)<=size[0] && y+field("h").getInt(panel)<=size[1] : "Panel leaves the screen";
            var top=method("navTop",int.class);
            for(int tab:new int[]{1,2,3,4,5,0}) {
                double px=x+side/2., py=(int)top.invoke(panel,tab)+Ui.dp(18);
                assert panel.navAt(px,py)==tab && panel.navAt(x+side+1,py)==-1 && panel.navAt(x+1,py)==-1;
                // Nothing has been painted yet, so this also covers a click before the first frame.
                assert panel.mouseClicked(mouse(px,py,MOUSE_BUTTON_LEFT),false);
                panel.mouseReleased(mouse(px,py,MOUSE_BUTTON_LEFT));
                assert page.getInt(panel)==tab;
            }
            // Some mods swallow the press and only pass the release on.
            double py=(int)top.invoke(panel,3)+Ui.dp(18);
            panel.mouseReleased(mouse(x+side/2.,py,MOUSE_BUTTON_LEFT));
            assert page.getInt(panel)==3;
            panel.mouseClicked(mouse(x+side/2.,(int)top.invoke(panel,1)+Ui.dp(18),MOUSE_BUTTON_RIGHT),false);
            assert page.getInt(panel)==3 : "Right button changed the page";
        }
        System.out.println("Menu at six window sizes OK");

        // Measuring: letters, whole lines and wrapped rows have to agree.
        for (String text:new String[]{"Tak Ingin Usai (Duet Version)","AV To Ty \u201cWaVe\u201d","\u591c\u306b\u99c6\u3051\u308b YOASOBI","Supercalifragilisticexpialidocious","a  b   c ","\u041f\u0440\u0438\u0432\u0435\u0442"})
            for (var face:new Ui.Face[]{Ui.SMALL,Ui.TITLE,new Ui.Face("hand",22),new Ui.Face("serif",30)}) {
                float[] at=Ui.places(text,face);
                assert at.length==text.codePointCount(0,text.length())+1 && Math.abs(at[at.length-1]-Ui.width(text,face))<.01f : text;
                for (int i=1;i<at.length;i++) {
                    assert at[i]>=at[i-1]-1 : text+" "+i;
                    String part=text.substring(0,text.offsetByCodePoints(0,i));
                    assert Math.abs(at[i]-Ui.width(part,face))<face.px()*.2f : text+" "+i+" "+at[i]+" "+Ui.width(part,face);
                }
                for (int wide=20;wide<500;wide+=17) {
                    int[] cuts=LyricsView.wrap(text,face,wide);
                    assert cuts[0]==0 && cuts[cuts.length-1]==text.length();
                    for (int i=1;i<cuts.length;i++) {
                        assert cuts[i]>cuts[i-1];
                        String row=text.substring(cuts[i-1],cuts[i]).stripTrailing();
                        assert row.codePointCount(0,row.length())<=1 || Ui.width(row,face)<=wide+face.px()*.2f : row+" in "+wide;
                    }
                }
            }
        float tight=Ui.width("AVAVAV",Ui.TITLE), loose=3*(Ui.width("A",Ui.TITLE)+Ui.width("V",Ui.TITLE));
        assert tight<loose-3 : "No kerning: "+tight+" "+loose;
        System.out.println("Text widths, places, wrapping and kerning OK");

        // Holding a slider: the click counts at once, only the release acts.
        field("clipBottom").setInt(panel,2160);
        int[] value={-1}, dropped={0};
        var slide=Class.forName("otw.music.MusicPanel$Slide").getDeclaredConstructors()[0]; slide.setAccessible(true);
        Object bar=slide.newInstance(1000,200,0,240000,1,(java.util.function.IntConsumer)v->value[0]=v,(Runnable)()->dropped[0]++);
        method("hit",int.class,int.class,int.class,int.class,Runnable.class).invoke(panel,990,1100,220,20,(Runnable)()->{
            try { field("held").set(panel,bar); } catch (Exception e) { throw new AssertionError(e); }
        });
        panel.mouseClicked(mouse(1050,1110,MOUSE_BUTTON_LEFT),false);
        assert value[0]==60000 && dropped[0]==0 : value[0];
        panel.mouseReleased(mouse(1500,1300,MOUSE_BUTTON_LEFT));
        assert value[0]==240000 && dropped[0]==1 && field("held").get(panel)==null : value[0];
        panel.mouseReleased(mouse(1500,1300,MOUSE_BUTTON_LEFT));
        assert dropped[0]==1;
        System.out.println("Dragging OK");
        int[] calls={0};
        method("hit",int.class,int.class,int.class,int.class,Runnable.class).invoke(panel,1500,1000,95,124,(Runnable)()->calls[0]++);
        panel.mouseClicked(mouse(1530,1036,MOUSE_BUTTON_RIGHT),false);
        assert calls[0]==0;
        panel.mouseClicked(mouse(1530,1036,MOUSE_BUTTON_LEFT),false);
        panel.mouseReleased(mouse(1530,1036,MOUSE_BUTTON_LEFT));
        assert calls[0]==1;

        for(int tab:new int[]{5,4,3,2,0,1}) {
            assert panel.keyPressed(key(KEY_F1+tab,0,0));
            assert page.getInt(panel)==tab;
        }
        assert panel.keyPressed(key(KEY_RETURN,KEYCODE_RETURN,0));
        assert panel.keyPressed(key(KEY_NUMPADENTER,KEYCODE_NUMPADENTER,0));

        // Naming a playlist creates and opens it.
        panel.keyPressed(key(KEY_F1+2,0,0));
        field("creating").setBoolean(panel,true);
        method("fieldState").invoke(panel);
        ((net.minecraft.client.gui.components.EditBox)field("query").get(panel)).setValue("Malam minggu");
        assert panel.keyPressed(key(KEY_RETURN,KEYCODE_RETURN,0));
        assert music.library.playlists.containsKey("Malam minggu") && field("selected").get(panel).equals("Malam minggu");
        assert page.getInt(panel)==2 && !field("creating").getBoolean(panel);
        var song=new Music.QueueItem("song","artist",null,"abcdefghijk","3:00",180,false);
        method("toggle",Music.QueueItem.class).invoke(panel,song);
        assert music.library.playlists.get("Malam minggu").equals(List.of(song)) && music.library.playlists.get("Favorit").isEmpty();
        method("toggle",Music.QueueItem.class).invoke(panel,song);
        assert music.library.playlists.get("Malam minggu").isEmpty();

        var lib=Music.class.getDeclaredField("libraryFile");
        lib.setAccessible(true);
        var file=java.nio.file.Files.createTempFile("playlist", ".json");
        lib.set(music,file);
        var collect=Music.class.getDeclaredMethod("collectSongs",PlaylistImport.Batch.class,Music.Library.class,int.class);
        collect.setAccessible(true);
        var batch=new PlaylistImport.Batch("Malam minggu",List.of(
            new PlaylistImport.Song("A","B","01234567890"),new PlaylistImport.Song("C","D","12345678901")));
        collect.invoke(music,batch,music.library,0);
        assert music.library.playlists.get("Malam minggu").isEmpty();
        var stored=new com.google.gson.Gson().fromJson(java.nio.file.Files.readString(file),Music.Library.class);
        assert stored.playlists.get("Malam minggu (2)").stream().map(Music.QueueItem::title).toList().equals(List.of("A","C"));
        var scheduler=Music.class.getDeclaredField("matches");
        scheduler.setAccessible(true);
        var onMatch=Music.class.getDeclaredMethod("matched",Music.QueueItem.class,Music.QueueItem.class);
        onMatch.setAccessible(true);
        var tasks=new java.util.LinkedHashMap<String,java.util.function.Consumer<List<Music.QueueItem>>>();
        var pool=new SpotifyMatches(tasks::put,(original,found)->{
            try { onMatch.invoke(music,original,found); } catch(Exception e) { throw new AssertionError(e); }
        });
        scheduler.set(music,pool);
        var songs=new java.util.ArrayList<PlaylistImport.Song>();
        for(int i=1;i<=100;i++) songs.add(new PlaylistImport.Song("Title "+i,"Artist",null));
        var spotify=new PlaylistImport.Batch("Instant",songs);
        collect.invoke(music,spotify,music.library,0);
        var instant=music.library.playlists.get("Instant");
        assert instant.size()==100 && instant.stream().allMatch(Music.QueueItem::pending);
        assert tasks.size()==3;
        var base=Music.class.getDeclaredField("base");
        base.setAccessible(true);
        var catalog=Music.class.getDeclaredField("catalog");
        catalog.setAccessible(true);
        base.set(music,"http://localhost");
        catalog.set(music,new Music.Catalog(List.of(),List.of(),true,"test"));
        music.playList(instant,99);
        music.playList(instant,99);
        assert music.current().equals(instant.getLast());
        assert tasks.size()==4 && tasks.containsKey("Title 100 Artist");
        var stop=Music.class.getDeclaredMethod("stop");
        stop.setAccessible(true);
        stop.invoke(music);
        base.set(music,null);
        catalog.set(music,null);
        for(int i=100;i>=1;i--) {
            int n=i==100?100:100-i;
            var found=new Music.QueueItem("Title "+n,"Artist",null,String.format(java.util.Locale.ROOT,"%011d",n),"",0,false);
            tasks.remove("Title "+n+" Artist").accept(List.of(found));
            assert instant.get(n-1).equals(found) && tasks.size()<=3;
        }
        assert !pool.busy() && tasks.isEmpty() && music.current()==null;
        var savedCache=new com.google.gson.Gson().fromJson(java.nio.file.Files.readString(file),Music.Library.class);
        assert savedCache.spotify.size()==100;
        music.library.spotify=savedCache.spotify;
        collect.invoke(music,spotify,music.library,0);
        assert tasks.isEmpty() && instant.equals(music.library.playlists.get("Instant (2)"));
        var unknown=new Music.QueueItem("Other","Artist",null,null,"",0,false);
        pool.enqueue(List.of(unknown,unknown));
        tasks.remove("Other Artist").accept(List.of());
        assert pool.failed(unknown);
        pool.prioritize(unknown);
        var late=tasks.remove("Other Artist");
        pool.reset();
        late.accept(List.of());
        assert !pool.failed(unknown) && !pool.busy();
        System.out.println("100 instant rows, priority, ordering, cache reload, retry and stale responses OK");
        java.nio.file.Files.delete(file);
        lib.set(music,null);
        System.out.println("Import order, persistence and duplicate names OK");

        var own=Music.class.getDeclaredField("personal"); own.setAccessible(true);
        var list=Music.class.getDeclaredField("queue"); list.setAccessible(true);
        own.setBoolean(music,true);
        var cursor=Music.class.getDeclaredField("index"); cursor.setAccessible(true); cursor.setInt(music,0);
        list.set(music,List.of(song));
        music.audio.playing=true;
        music.lyricsHud.play(new Track(song.videoId(),song.title(),song.artist(),null,180000,false,()->155000));
        method("openQuick").invoke(panel);
        assert field("quick").get(panel)!=null;
        assert ((net.minecraft.client.gui.components.EditBox)field("zoneName").get(panel)).getValue().equals("base");
        panel.keyPressed(key(KEY_F1+4,0,0));
        assert page.getInt(panel)==2 : "Background tab changed";
        panel.keyPressed(key(KEY_ESCAPE,0,0));
        assert field("quick").get(panel)==null && music.ownQueue() && music.audio.playing;
        own.setBoolean(music,false);
        music.audio.playing=false;
        list.set(music,List.of());
        music.lyricsHud.clear();
        System.out.println("Quick Zone name, keyboard isolation and cancel OK");
        var area=Music.class.getDeclaredField("area"); area.setAccessible(true);
        area.set(music,new Music.Area("base","*","minecraft:overworld",0,0,100.,50,"",
            List.of("abcdefghijk"),"song","artist","3:00",1000000,null,null));
        method("zone").invoke(panel);
        assert page.getInt(panel)==MusicPanel.QUEUE && music.inZone();
        music.jump(1);
        assert panel.mouseScrolled(1900,900,0,-1);
        assert music.inZone() : "Browsing the zone queue left the zone";
        System.out.println("Buttons, F1-F6, Enter, playlists and zone queue OK");
    }
}
