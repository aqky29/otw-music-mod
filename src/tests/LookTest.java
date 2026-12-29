package otw.music;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import otw.music.Karaoke.Line;
import otw.music.Style.*;

/** Settings, share codes, the LyricsPlus import, lyric files and the clock of other apps. */
public class LookTest {
    private static void check(boolean ok,String what) { if (!ok) throw new AssertionError(what); }

    private static void cameraTests() {
        for (int rate:new int[]{44100,48000,96000}) {
            var hits=new BeatDetector(rate,3000);
            var steady=new BeatDetector(rate,0);
            var silence=new BeatDetector(rate,0);
            short[] block=new short[2*997];
            for (int start=0;start<rate*5;start+=997) {
                Arrays.fill(block,(short)0);
                silence.accept(block,block.length,2);
                for (int i=0;i<997;i++) {
                    double t=(start+i)/(double)rate;
                    block[2*i+1]=(short)(t%.5<.08 ? Math.sin(2*Math.PI*100*t)*24000 : 0);
                }
                hits.accept(block,block.length,2);
                Arrays.fill(block,(short)7000);
                steady.accept(block,block.length,2);
            }
            check(silence.at(5000).ms()==-1 && steady.at(5000).period()==0,"False beat");
            check(hits.at(2999).ms()==-1 && hits.at(4999).ms()==4500,"Future buffered hit");
            var pulse=hits.at(5000);
            check(pulse.ms()==5000 && pulse.period()==500 && pulse.rhythmic(5050) && !pulse.rhythmic(6250),"Beat period");
        }
        var clock=new Track.Clock() {
            public long ms() { return 5000; }
            public BeatDetector.Pulse pulse() { return new BeatDetector.Pulse(5000,500); }
        };
        var song=new Track("test","Test","",null,70000,false,clock);
        var free=CameraTiming.next(song,5000,5000,8000,true);
        check(!free.ready(12649,12649,new BeatDetector.Pulse(12649,500)) &&
                free.ready(13000,13000,new BeatDetector.Pulse(13000,500)) &&
                !free.ready(13000,13000,BeatDetector.NONE) && free.ready(13600,13600,BeatDetector.NONE),"Instrumental");
        song.offsetMs=350;
        song.lyrics(new LyricsHud.Payload("",true,List.of(new Line(1000,17000,"Satu",List.of(
                new Karaoke.Part(12000,17000,"Satu"))),new Line(17500,22000,"Dua",null))));
        long start=song.now(-100);
        var cue=CameraTiming.next(song,start,5000,8000,true);
        check(cue.at()==17000 && cue.open()==17000 && start==5400,"Held line and offsets");
        var motion=new CameraTiming(song,start,cue.at(),true);
        check(motion.progress(12400)==motion.progress(16800) && motion.progress(12100)<motion.progress(12400),"Hold");
        song.lyrics(new LyricsHud.Payload("",true,List.of(new Line(8000,12700,"A",null),
                new Line(13200,13300,"B",null),new Line(13400,14200,"C",null))));
        cue=CameraTiming.next(song,start,5000,7800,true);
        check(cue.at()==13400 && cue.open()==13305,"Prefer coincident beat");
        check(cue.ready(13380,12980,new BeatDetector.Pulse(12970,500)) &&
              !cue.ready(13380,12980,new BeatDetector.Pulse(12970,0)) &&
              cue.ready(13400,13000,BeatDetector.NONE),"Beat or phrase");
        check(CameraTiming.next(song,start,5000,8000,false).at()==13400,"Sync off");
        Style style=new Style();
        for (int fov:new int[]{48,60,70,88,100}) for (double aspect:new double[]{1,4./3,16./9,21./9}) {
            var lens=new CameraPlan.Lens(fov,aspect,1.8,true);
            var behind=CameraPlan.skyRail(lens,0,style,0,1);
            var sky=CameraPlan.sky(lens,behind,style.afkDepth,net.minecraft.world.phys.Vec3.ZERO);
            check(sky.center().z>0 && sky.center().y>5 && Math.abs(sky.center().distanceTo(behind.at(.5))-28)<.001,"Sky anchor");
            for (double t:new double[]{0,.5,1}) {
                var frame=lens.frame(behind,t);
                check(frame.offset().z<0 && frame.pitch()<0 && frame.top()>.38 && frame.foot()<.96,"Sky framing "+frame);
            }
            for (int ring:new int[]{0,1,2,4}) {
                var path=CameraPlan.candidate(ring,0,0,CameraPlan.Part.VERSE,style,lens);
                double size=lens.frame(path,.5).size();
                check(switch(ring) {
                    case 0 -> size>.45 && size<.60;
                    case 1 -> size>.65 && size<.80;
                    case 2 -> size>.25 && size<.35;
                    default -> size>.1 && size<.21;
                },"FOV "+fov+" aspect "+aspect+" ring "+ring+" size "+size);
            }
        }
        var lens=new CameraPlan.Lens(70,16./9,1.8,true);
        var history=new CameraPlan.Rail[3];
        var part=CameraPlan.Part.VERSE;
        var first=CameraPlan.candidate(18,0,0,part,style,lens);
        double clear=CameraPlan.score(first,part,0,history,1,1,lens,0);
        check(Double.isFinite(clear) && clear>CameraPlan.score(first,part,0,history,.1,1,lens,0),"Wall backdrop");
        history[0]=first;
        check(CameraPlan.score(first,part,0,history,1,1,lens,0)<clear-4,"Repeat angle");
        System.out.println("Beat detection, output clock, held vocals, offsets, framing, scenery and variety OK");
    }

    public static void main(String[] args) throws Exception {
        cameraTests();
        Path config=Path.of(args[0]);
        var camera=new Style();
        check(camera.cameraStyle==Direction.ADAPTIVE && camera.autoCamera && camera.vignetteStrength==25 &&
                camera.afkSeconds==30 && camera.musicSync && camera.adaptiveText && camera.cinematicHideHud,"AFK defaults");
        camera.cameraStyle=Direction.DYNAMIC;
        camera.cameraSpeed=Speed.FAST;
        camera.vignetteStrength=160;
        camera.afkDepth=130;
        camera.cameraFocus=Focus.SCENERY;
        camera.shotSeconds=2;
        var recovered=camera.copy();
        check(recovered.shotSeconds==8 && recovered.vignetteStrength==100 && recovered.cameraStyle==Direction.DYNAMIC,"AFK repair");
        var shared=new Style().with(camera.code());
        check(recovered.afkDepth==100 && shared.afkDepth==75 && shared.cameraStyle==Direction.ADAPTIVE &&
                recovered.cameraFocus==Focus.SCENERY && shared.cameraFocus==Focus.MIXED,"Personal AFK settings");
        var moves=EnumSet.noneOf(CameraPlan.Move.class);
        for (var part:CameraPlan.Part.values()) for (int shot=0;shot<5;shot++) {
            camera.shotSeconds=0;
            int seconds=CameraPlan.seconds(camera,part,shot);
            check(seconds>=8 && seconds<=15,"Cut timing");
            boolean room=false;
            for (int i=0;i<48;i++) {
                var path=CameraPlan.candidate(i,shot,0,part,camera,new CameraPlan.Lens(70,16./9,1.8,true));
                moves.add(path.move());
                check(!path.safe(v->Math.abs(v.x)<.2 && Math.abs(v.z)<.2),"One-block fallback");
                if (path.safe(v->Math.abs(v.x)<1.2 && Math.abs(v.z)<1.2 && v.y<.65)) room=true;
                if (path.safe(v->v.z<.01)) for (int k=0;k<100;k++) check(path.at(k*.01).z<.02,"Wall");
                for (int k=0;k<=100;k++) check(path.at(k*.01).length()>.9,"Player collision");
            }
            check(room,"No close camera");
        }
        check(moves.size()==8,"Missing camera motion "+moves);
        var arc=new CameraPlan.Rail(CameraPlan.Move.ORBIT,0,5,0,1,1,false);
        check(arc.at(0).z<4.95 && arc.at(1).z<4.95 && !arc.safe(v->v.z<4.95),"Obstacle mid-orbit");
        var bridge=new CameraPlan.Rail(CameraPlan.Move.OUT,0,1.25,.62,1,1,false,CameraPlan.View.SPAN);
        check(bridge.at(1).z>bridge.at(0).z+2 && !bridge.safe(v->Math.abs(v.z-3)>.2),"Bridge travel and clearance");
        System.out.println("Eight camera moves, wall, orbit, tight room and timing OK");

        // A code carries the whole look and nothing personal.
        var dice=new Random(5);
        int longest=0;
        Set<String> own=new TreeSet<>(), carried=new TreeSet<>();
        for (int i=0;i<300;i++) {
            Style sender=Style.surprise(new Style(),dice), receiver=new Style();
            sender.cardX=dice.nextInt(1000)/1000f; sender.lyricsScale=60+dice.nextInt(240); sender.world3d=true; sender.useWindowsMedia=true; sender.showToast=true;
            receiver.infoFps=true;
            Style got=receiver.with("coba ini "+sender.code()+" bagus");
            check(got!=null && got.infoFps && !got.world3d && !got.useWindowsMedia && !got.showToast,"A code changed personal settings");
            for (var entry:sender.json().entrySet()) {
                boolean same=entry.getValue().equals(got.json().get(entry.getKey()));
                if (!same) own.add(entry.getKey()); else carried.add(entry.getKey());
            }
            longest=Math.max(longest,sender.code().length());
            check(sender.code().length()<200,"Code does not fit in a chat line: "+sender.code().length());
        }
        check(own.equals(Set.of("infoFps","world3d","useWindowsMedia","showToast")),"Not carried: "+own);
        check(new Style().with("halo")==null && new Style().with(null)==null && new Style().with("OTW1.AAAA")==null,"Nonsense was accepted");
        String huge="{\"cardOpacity\":"+" ".repeat(5_000_000)+"1}";
        var out=new java.io.ByteArrayOutputStream();
        try (var zip=new java.util.zip.DeflaterOutputStream(out,new java.util.zip.Deflater(9,true))) { zip.write(huge.getBytes()); }
        check(new Style().with("OTW1."+Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray()))==null,"A code can unpack to anything");
        // Values of a newer version, wrong types and wrong numbers.
        Style odd=Style.read(JsonParser.parseString("{\"cardStyle\":\"HOLOGRAM\",\"cardScale\":9000,\"cardX\":-3,\"showCard\":\"yes\",\"contextLines\":2.5,\"later\":1,\"lyricsFont\":null}").getAsJsonObject());
        check(odd.cardStyle==Card.CARD && odd.cardScale==200 && odd.cardX==0 && odd.showCard && odd.contextLines==2 && odd.lyricsFont==Lettering.SMOOTH,"Unusable values");
        System.out.println("Longest code "+longest+", share codes and repair OK");

        // Store, undo, profiles.
        var store=new Style.Store(config);
        check(store.fresh,"New store");
        store.style.cardScale=130;
        store.style.afkDepth=0;
        store.look(Look.SIGN.on(store.style));
        check(store.style.lyricsFx==Effect.NEON && store.style.cardScale==130,"A look changed the size");
        store.look(Look.STORY.on(store.style));
        store.keep();
        store.undo();
        check(store.style.lyricsFx==Effect.NONE && store.style.lyricsFont==Lettering.SMOOTH && store.style.cardScale==130 && store.before==null,"Undo");
        store.poll(true);
        var again=new Style.Store(config);
        check(again.style.afkDepth==0,"Flat AFK lyrics setting lost");
        check(!again.fresh && again.style.cardScale==130 && again.paste(again.profiles.get("Profil 1")) && again.style.lyricsFont==Lettering.ELEGANT,"Saved settings");
        Files.writeString(config.resolve("otwmusic-style.json"),"{broken");
        var broken=new Style.Store(config);
        broken.style.cardScale=70;
        broken.poll(true);
        check(Files.readString(config.resolve("otwmusic-style.json")).equals("{broken"),"A file the user can repair was overwritten");

        // LyricsPlus
        Files.writeString(config.resolve("lyricsplus.json"),"""
            {"cardStyle":"VINYL","accent":"GOLD","progressStyle":"THICK","cardAnchor":"BOTTOM_LEFT","lyricsFont":"PIXEL","lyricsFx":"OUTLINE",
             "lyricsPlacement":"CUSTOM","lyricsX":0.9,"lyricsY":0.1,"uppercase":true,"xRing":true,"xTrail":true,"toastX":-1.0,"useWindowsMedia":true,"unknown":[1]}""");
        check(broken.adopt() && broken.style.cardStyle==Card.VINYL && broken.style.accent==Accent.GOLD && broken.style.progressStyle==Progress.THICK
            && broken.style.cardX==0 && broken.style.cardY==1 && broken.style.lyricsFont==Lettering.PIXEL && broken.style.lyricsFx==Effect.OUTLINE
            && broken.style.lyricsPlacement==Placement.CUSTOM && broken.style.uppercase && broken.style.worldShape==Shape.RING && broken.style.worldTrail
            && !broken.style.worldEcho && broken.style.toastX==.5f && broken.style.useWindowsMedia,"LyricsPlus import");
        if (args.length>1) {
            Files.copy(Path.of(args[1]),config.resolve("lyricsplus.json"),StandardCopyOption.REPLACE_EXISTING);
            check(broken.adopt(),"The real LyricsPlus file");
            System.out.println("Imported "+broken.style.code());
        }
        for (Look look:Look.values()) check(look.on(new Style())!=null,"Look");
        check(Look.of("dQw4w9WgXcQ")==Look.of("dQw4w9WgXcQ"),"A song keeps its look");
        System.out.println("Store, looks, profiles and LyricsPlus import OK");

        // Lyric files
        var timed=Track.parse("[ar:Rama]\n[00:12.50]Satu\n[00:05.2][00:20:123]Dua <00:06.00>kali\n\n[01:00]\nkata tanpa waktu","x");
        check(timed.synced() && timed.lines().stream().map(Line::timeMs).toList().equals(List.of(5200L,12500L,20123L,60000L))
            && timed.lines().getFirst().text().equals("Dua kali") && timed.lines().getLast().text().equals(Track.REST),"LRC: "+timed);
        check(!Track.parse("Satu\nDua","x").synced() && Track.parse("  \n ","x")==null && Track.parse(null,"x")==null,"Plain lyrics");
        long[] now={0};
        var song=new Track("k","Judul","Artis",null,60000,false,()->now[0]);
        song.lyrics(new LyricsHud.Payload("",true,List.of(new Line(5000,8000,"Satu",null),new Line(20000,22000,"Dua",null),new Line(23000,24000,"Tiga",null))));
        check(song.lines.stream().map(Line::text).toList().equals(List.of("♪","Satu","♪","Dua","Tiga")) && song.lines.get(2).timeMs()==8400,"Rests");
        check(song.index(-1)==-1 && song.index(0)==0 && song.index(5000)==1 && song.index(99999)==4 && song.until(4)==60000,"Current line");
        song.offsetMs=300; now[0]=4600;
        check(song.index(song.now(100))==1,"Timing of a song and of all songs add up");
        var lines=new ArrayList<Line>();
        String[] words={"a satu","b dua","REFF, ya","kita lagi","c tiga","reff ya","Kita lagi!","d empat"};
        for (int i=0;i<words.length;i++) lines.add(new Line(i*1000L,0,words[i],null));
        boolean[] chorus=Track.chorus(lines);
        check(!chorus[0] && !chorus[1] && chorus[2] && chorus[3] && !chorus[4] && chorus[5] && chorus[6] && !chorus[7],"Chorus "+Arrays.toString(chorus));
        System.out.println("Lyric files, rests, timing and chorus OK");

        // Library files of 0.10 have no plays, kept lines or offsets.
        var old=Style.GSON.fromJson("{\"recent\":[],\"playlists\":{\"Sore\":[]},\"plays\":null,\"kept\":[null]}",Music.Library.class);
        old.repair();
        check(old.plays.isEmpty() && old.kept.isEmpty() && old.offsets.isEmpty() && old.lyrics.isEmpty() && old.playlists.containsKey("Favorit"),"Old library");
        check(Music.plainTitle("Lagu (Official Music Video) [HD]").equals("Lagu") && Music.plainTitle("(Official Video)").equals("(Official Video)")
            && Music.plainTitle("Lagu (Live)").equals("Lagu (Live)"),"Title for the search");

        // Corners of 0.10
        var music=new Music(config.resolve("other"));
        check(music.corner().equals("tr"),"The card starts where it was in 0.10");
        music.corner("bl");
        check(music.corner().equals("bl") && music.lyricsHud.looks.style.cardX==0 && music.lyricsHud.looks.style.cardY==1,"Corner command");
        music.lyricsHud.looks.style.cardX=.3f;
        check(music.corner().isEmpty(),"A dragged card has no corner");

        // Time of other apps
        long[] clock={1_800_000_000_000L};
        var at=new Media.Position(()->clock[0]);
        at.set(10000,clock[0]-2000,200000,true);
        check(at.ms()==12000,"Time since the report counts");
        clock[0]+=5000;
        check(at.ms()==17000 && !at.paused(),"Time runs on");
        at.set(17000,clock[0],200000,false);
        clock[0]+=5000;
        check(at.ms()==17000 && at.paused(),"Paused");
        at.set(199000,clock[0],200000,true); clock[0]+=60000;
        check(at.ms()==200000,"Stops at the end");
        var unknown=new Media.Position(()->clock[0]);
        unknown.set(0,0,0,true); clock[0]+=4000;
        unknown.set(0,0,0,false); clock[0]+=9000;
        check(unknown.ms()==4000,"A browser without times counts from the start: "+unknown.ms());
        check(Media.name("Spotify.exe").equals("Spotify") && Media.name("308046B0AF4A39CB").equals("Firefox") && Media.name("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify").equals("Spotify")
            && Media.name("Contoso.Player_x1!App").equals("Player") && Media.name(null).equals("PC"),"App names");
        for (int i=0;i<=20;i++) {
            int all=1280+i*37, size=200+i*11;
            float part=i/20f;
            check(Math.abs(Overlay.part(Overlay.place(part,size,all),size,all)-part)<.002f,"Dragging lands where it was dropped");
        }
        System.out.println("Old files, corners and other apps OK");
    }
}
