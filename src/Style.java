package otw.music;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * How the song card and the lyrics look. Field names follow LyricsPlus where both mods have the same
 * option, so its settings file can be read as is.
 */
final class Style {
    interface Named { String label(); }

    enum Card implements Named {
        CARD("Kartu"), GLASS("Kaca"), MINIMAL("Minimal"), COMPACT("Ringkas"), VINYL("Piringan"), POSTER("Poster");
        private final String label;
        Card(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Accent implements Named {
        ALBUM("Warna sampul",0), WHITE("Putih",0xF4F5F7), GREEN("Hijau",0x4ADE80), CYAN("Toska",0x22D3EE), BLUE("Biru",0x60A5FA),
        PURPLE("Ungu",0xA78BFA), PINK("Pink",0xF472B6), RED("Merah",0xF87171), ORANGE("Oranye",0xFB923C), GOLD("Emas",0xFACC15);
        private final String label;
        final int rgb;
        Accent(String label,int rgb) { this.label=label; this.rgb=rgb; }
        public String label() { return label; }
    }
    enum Progress implements Named {
        LINE("Garis"), THICK("Tebal"), SEGMENTS("Kotak-kotak");
        private final String label;
        Progress(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Placement implements Named {
        BELOW_CARD("Di kartu"), TOP_CENTER("Atas"), CENTER("Tengah"), ABOVE_HOTBAR("Atas hotbar"), CUSTOM("Bebas");
        private final String label;
        Placement(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Align implements Named {
        AUTO("Otomatis"), LEFT("Kiri"), CENTER("Tengah"), RIGHT("Kanan");
        private final String label;
        Align(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Change implements Named {
        SCROLL("Geser"), FADE("Pudar"), POP("Muncul");
        private final String label;
        Change(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Lettering implements Named {
        SMOOTH("Halus","b"), DEFAULT("Minecraft","mc"), BOLD("Tebal","bold"), SERIF("Serif","serif"), ELEGANT("Elegan","elegant"),
        ITALIC("Miring","italic"), HAND("Tulisan tangan","hand"), PIXEL("Piksel","pixel");
        private final String label;
        final String family;
        Lettering(String label,String family) { this.label=label; this.family=family; }
        public String label() { return label; }
    }
    enum Effect implements Named {
        NONE("Polos"), OUTLINE("Garis tepi"), NEON("Neon"), GOLD("Emas"), FIRE("Api"), ICE("Es"), RAINBOW("Pelangi"), CANDY("Permen"),
        RETRO("Retro"), GLITCH("Glitch"), GHOST("Hantu"), SHAKE("Getar"), DEPTH("Timbul"), WAVE("Ombak"), SPARKLE("Kilau");
        private final String label;
        Effect(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Spot implements Named {
        SCATTER("Menyebar"), CENTER("Di depan"), FOLLOW("Ikut pandangan");
        private final String label;
        Spot(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Layout implements Named {
        LINES("Baris"), WORDS("Kata"), STACK("Tumpuk"), ARC("Lengkung"), DEPTH("Berlapis");
        private final String label;
        Layout(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Enter implements Named {
        FOCUS("Fokus"), TYPE("Ketik"), FADE("Pudar"), POP("Membesar"), SLIDE("Geser"), DROP("Jatuh"), GATHER("Berkumpul");
        private final String label;
        Enter(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Exit implements Named {
        LIGHT("Jadi cahaya"), DRIFT("Melayang"), FADE("Pudar"), SHRINK("Mengecil"), FALL("Jatuh"), ZOOM("Mendekat");
        private final String label;
        Exit(String label) { this.label=label; }
        public String label() { return label; }
    }
    /** Special shapes. Only one at a time, because each decides where the words go. */
    /** What is behind the lyrics on the whole screen. */
    enum Direction implements Named {
        ADAPTIVE("Adaptive"), RELAXED("Relaxed"), DYNAMIC("Dynamic"), STATIC("Static"), PANORAMA("Panorama");
        final String label;
        Direction(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Focus implements Named {
        MIXED("Bergantian"), SCENERY("Sekitar"), PLAYER("Karakter"), SKY("Langit");
        final String label;
        Focus(String label) { this.label=label; }
        public String label() { return label; }
    }
    enum Speed implements Named {
        SLOW("Lambat",.65), NORMAL("Normal",1), FAST("Cepat",1.3);
        final String label;
        final double factor;
        Speed(String label,double factor) { this.label=label; this.factor=factor; }
        public String label() { return label; }
    }
    enum Scene implements Named {
        GAME("Dunia game"), COVER("Warna sampul");
        final String label;
        Scene(String label) { this.label=label; }
        @Override public String label() { return label; }
    }
    enum Shape implements Named {
        NORMAL("Biasa"), GIANT("Raksasa"), RING("Cincin"), SPIN("Berputar"), LAND("Jatuh ke tanah"), SHOOT("Ditembakkan"), RAIN("Hujan kata");
        private final String label;
        Shape(String label) { this.label=label; }
        public String label() { return label; }
    }

    // Song card
    boolean showCard=true, showCover=true, showProgress=true, showTimes=true, showEqualizer=false, showSource=false,
        timeRemaining=true, cardBorder=false;
    Card cardStyle=Card.CARD;
    Accent accent=Accent.ALBUM;
    Progress progressStyle=Progress.LINE;
    int cardOpacity=88, cardScale=100, cardWidth=100;
    /** Places are fractions of the free space, so they survive another window size. */
    float cardX=1, cardY=0;

    // Lyrics on the screen
    boolean showLyrics=true, showPreviousLine=false, lyricsBackground=true, boldActive=false, uppercase=false, smoothScroll=true,
        lineProgress=false, instrumentalCountdown=true, karaoke=true;
    Placement lyricsPlacement=Placement.BELOW_CARD;
    Align lyricsAlign=Align.AUTO;
    Change lyricsAnim=Change.SCROLL;
    Lettering lyricsFont=Lettering.SMOOTH;
    Effect lyricsFx=Effect.NONE;
    Accent lyricsColor=Accent.WHITE;
    int lyricsScale=100, contextLines=2, lyricsBgOpacity=60, lyricsFxStrength=70;
    float lyricsX=.5f, lyricsY=.75f;

    // Lyrics in the world
    boolean world3d=false, worldHideFlat=true, worldAnimate=true, worldElytra=true, worldThroughWalls=false, worldNextLine=false,
        worldAvoidBlocks=true, worldTitle=true, solid3d=false, worldEcho=false, worldCrumble=false, worldTrail=false, worldDodge=false,
        worldLight=true;
    Lettering worldFont=Lettering.SMOOTH;
    Effect worldEffect=Effect.NONE;
    Accent worldColor=Accent.ALBUM;
    Spot worldPlacement=Spot.SCATTER;
    Layout worldLayout=Layout.LINES;
    Enter worldEnter=Enter.FOCUS;
    Exit worldExit=Exit.LIGHT;
    Shape worldShape=Shape.NORMAL;
    int worldDistance=12, worldScale=100, worldOpacity=100, worldEffectStrength=70, solidDepth=4;

    // Both
    boolean chorusMoments=true, worldReactive=true;

    // The rest of the screen. Not part of a look.
    boolean showToast=false, hideWhenPaused=false, hideInMenus=false, fadeOnDamage=true, afkVideo=false,
        infoFps=false, infoPing=false, infoClock=false, clock24=true;
    int toastSeconds=4, afkSeconds=30;
    Scene afkScene=Scene.GAME;
    Direction cameraStyle=Direction.ADAPTIVE;
    Focus cameraFocus=Focus.MIXED;
    Speed cameraSpeed=Speed.SLOW;
    boolean autoCamera=true, musicSync=true, adaptiveText=true, cinematicHideHud=true;
    int vignetteStrength=25, shotSeconds=0, afkDepth=75;
    float infoX=0, infoY=.5f, toastX=.5f, toastY=0;

    // Behaviour
    boolean lookPerSong=false, useWindowsMedia=false, ignoreBrowsers=false, songHistory=true, uiSounds=true;

    /** Not carried by share codes and looks. */
    private static final Set<String> OWN=Set.of("lookPerSong","useWindowsMedia","ignoreBrowsers","songHistory","uiSounds","showToast",
        "hideWhenPaused","hideInMenus","fadeOnDamage","afkVideo","afkSeconds","afkScene","cameraStyle","cameraSpeed","autoCamera","musicSync",
        "adaptiveText","cinematicHideHud","vignetteStrength","shotSeconds","afkDepth","cameraFocus","toastSeconds","infoFps","infoPing","infoClock","clock24",
        "infoX","infoY","toastX","toastY","showCard","showLyrics","world3d");
    static final Gson GSON=new Gson();

    /**
     * What a share code leaves out. These are the defaults of the first version with codes, so that codes
     * people already shared keep their look. Newer defaults are spelled out in a code.
     */
    private static Style base() {
        var style=new Style();
        style.worldEnter=Enter.TYPE; style.worldExit=Exit.DRIFT; style.worldLight=false;
        return style;
    }
    Style copy() { return read(json()); }
    JsonObject json() { return GSON.toJsonTree(this).getAsJsonObject(); }

    /** Unknown and unusable values fall back to the defaults. */
    static Style read(JsonObject json) {
        var clean=new Style().json();
        for (String key:List.copyOf(clean.keySet())) {
            JsonElement value=json.get(key);
            if (value==null || !value.isJsonPrimitive()) continue;
            var fallback=clean.getAsJsonPrimitive(key);
            var given=value.getAsJsonPrimitive();
            boolean fits=fallback.isBoolean() ? given.isBoolean() : fallback.isString() ? given.isString()
                : given.isNumber() && (fallback.getAsString().contains(".") || given.getAsDouble()==given.getAsInt());
            if (fits) clean.add(key,value);
        }
        Style style;
        try { style=GSON.fromJson(clean,Style.class); }
        catch (JsonParseException e) { return new Style(); }
        style.repair();
        return style;
    }
    private void repair() {
        Style plain=new Style();
        for (var field:Style.class.getDeclaredFields()) {
            if (!field.getType().isEnum()) continue;
            try { if (field.get(this)==null) field.set(this,field.get(plain)); } // a value of a newer version
            catch (IllegalAccessException e) { throw new AssertionError(e); }
        }
        cardOpacity=Math.clamp(cardOpacity,0,100); cardScale=Math.clamp(cardScale,50,200); cardWidth=Math.clamp(cardWidth,60,180);
        lyricsScale=Math.clamp(lyricsScale,60,300); contextLines=Math.clamp(contextLines,0,6);
        lyricsBgOpacity=Math.clamp(lyricsBgOpacity,0,100); lyricsFxStrength=Math.clamp(lyricsFxStrength,10,100);
        worldDistance=Math.clamp(worldDistance,4,40); worldScale=Math.clamp(worldScale,40,300); worldOpacity=Math.clamp(worldOpacity,20,100);
        worldEffectStrength=Math.clamp(worldEffectStrength,10,100); solidDepth=Math.clamp(solidDepth,1,12);
        vignetteStrength=Math.clamp(vignetteStrength,0,100);
        afkDepth=Math.clamp(afkDepth,0,100);
        shotSeconds=shotSeconds==0 ? 0 : Math.clamp(shotSeconds,8,30);
        toastSeconds=Math.clamp(toastSeconds,2,12); afkSeconds=Math.clamp(afkSeconds,10,300);
        cardX=part(cardX); cardY=part(cardY); lyricsX=part(lyricsX); lyricsY=part(lyricsY);
        infoX=part(infoX); infoY=part(infoY); toastX=part(toastX); toastY=part(toastY);
    }
    private static float part(float value) { return Float.isNaN(value) ? 0 : Math.clamp(value,0f,1f); }

    // Share codes --------------------------------------------------------------

    private static final String MARK="OTW1.";
    /** Known words, so a code does not have to spell them. Codes that people already shared need exactly this text: never change it. */
    private static final byte[] WORDS="""
        CARD GLASS MINIMAL COMPACT VINYL POSTER ALBUM WHITE GREEN CYAN BLUE PURPLE PINK RED ORANGE GOLD LINE THICK SEGMENTS BELOW_CARD TOP_CENTER CENTER \
        ABOVE_HOTBAR CUSTOM AUTO LEFT RIGHT SCROLL FADE POP SMOOTH DEFAULT BOLD SERIF ELEGANT ITALIC HAND PIXEL NONE OUTLINE NEON FIRE ICE RAINBOW CANDY \
        RETRO GLITCH GHOST SHAKE DEPTH WAVE SPARKLE SCATTER FOLLOW LINES WORDS STACK ARC TYPE SLIDE DROP GATHER DRIFT SHRINK FALL ZOOM NORMAL GIANT RING \
        SPIN LAND SHOOT RAIN showCover showProgress showTimes showEqualizer showSource timeRemaining cardBorder cardStyle accent progressStyle \
        cardOpacity cardScale cardWidth cardX cardY showLyrics showPreviousLine lyricsBackground boldActive uppercase smoothScroll lineProgress \
        instrumentalCountdown karaoke lyricsPlacement lyricsAlign lyricsAnim lyricsFont lyricsFx lyricsColor lyricsScale contextLines lyricsBgOpacity \
        lyricsFxStrength lyricsX lyricsY worldHideFlat worldAnimate worldElytra worldThroughWalls worldNextLine worldAvoidBlocks worldTitle solid3d \
        worldEcho worldCrumble worldTrail worldDodge worldFont worldEffect worldColor worldPlacement worldLayout worldEnter worldExit worldShape \
        worldDistance worldScale worldOpacity worldEffectStrength solidDepth chorusMoments worldReactive""".replaceAll(" ?([a-z]\\w+)",",\"$1\":\"")
        .getBytes(StandardCharsets.US_ASCII);

    String code() {
        JsonObject look=json(), plain=base().json();
        // Only what differs from the base, which keeps the code short enough for chat.
        for (String key:List.copyOf(look.keySet())) if (OWN.contains(key) || look.get(key).equals(plain.get(key))) look.remove(key);
        for (String key:look.keySet()) // Whole pixels are all a position needs.
            if (key.endsWith("X") || key.endsWith("Y")) look.addProperty(key,Math.round(look.get(key).getAsFloat()*1000)/1000f);
        var out=new ByteArrayOutputStream();
        var deflater=new Deflater(9,true);
        deflater.setDictionary(WORDS);
        try (var zip=new DeflaterOutputStream(out,deflater)) { zip.write(look.toString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException e) { throw new UncheckedIOException(e); }
        finally { deflater.end(); }
        return MARK+Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }
    /** This style with the look of a code, or null when the text holds none. */
    Style with(String code) {
        var match=java.util.regex.Pattern.compile("OTW1\\.([A-Za-z0-9_-]{2,2000})").matcher(code==null?"":code);
        if (!match.find()) return null;
        var inflater=new Inflater(true);
        inflater.setDictionary(WORDS);
        try (var zip=new InflaterInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(match.group(1))),inflater)) {
            byte[] raw=zip.readNBytes(16385);
            if (raw.length>16384) return null;
            return with(JsonParser.parseString(new String(raw,StandardCharsets.UTF_8)).getAsJsonObject());
        } catch (IOException | RuntimeException bad) { return null; }
        finally { inflater.end(); }
    }
    private Style with(JsonObject look) {
        JsonObject all=base().json(), own=json();
        for (String key:look.keySet()) if (!OWN.contains(key)) all.add(key,look.get(key));
        for (String key:OWN) all.add(key,own.get(key));
        return read(all);
    }

    // Ready looks --------------------------------------------------------------

    enum Look implements Named {
        PLAIN("Bersih",Lettering.SMOOTH,Effect.NONE,0xF4F5F7) { void set(Style s) {} },
        SIGN("Papan neon",Lettering.BOLD,Effect.NEON,0xF472B6) {
            void set(Style s) { s.cardStyle=Card.GLASS; s.worldLayout=Layout.WORDS; s.worldEnter=Enter.POP; }
        },
        POSTER("Poster",Lettering.BOLD,Effect.OUTLINE,0xFACC15) {
            void set(Style s) {
                s.uppercase=true; s.worldLayout=Layout.STACK; s.worldEnter=Enter.DROP; s.worldExit=Exit.SHRINK;
                s.progressStyle=Progress.THICK; s.cardStyle=Card.POSTER;
            }
        },
        STORY("Cerita",Lettering.ELEGANT,Effect.NONE,0xF4F5F7) {
            void set(Style s) {
                s.cardStyle=Card.MINIMAL; s.lyricsAnim=Change.FADE; s.lyricsBackground=false; s.worldEnter=Enter.FADE; s.worldExit=Exit.FADE;
                s.lyricsColor=s.worldColor=Accent.WHITE;
            }
        },
        ARCADE("Arkade",Lettering.PIXEL,Effect.RETRO,0xF4F5F7) {
            void set(Style s) {
                s.uppercase=true; s.progressStyle=Progress.SEGMENTS; s.lyricsAnim=Change.POP; s.worldEnter=Enter.TYPE; s.worldExit=Exit.FALL;
            }
        },
        FROST("Beku",Lettering.SERIF,Effect.ICE,0x9BE3FF) { void set(Style s) { s.cardStyle=Card.GLASS; s.worldEnter=Enter.SLIDE; } },
        CAMPFIRE("Api unggun",Lettering.DEFAULT,Effect.FIRE,0xFB923C) { void set(Style s) { s.accent=Accent.ORANGE; s.worldEnter=Enter.POP; } },
        DREAM("Mimpi",Lettering.HAND,Effect.WAVE,0xA78BFA) {
            void set(Style s) {
                s.cardStyle=Card.VINYL; s.lyricsColor=s.worldColor=Accent.PURPLE; s.worldLayout=Layout.ARC; s.worldEnter=Enter.FADE; s.worldExit=Exit.ZOOM;
            }
        },
        AWARD("Piala",Lettering.SERIF,Effect.GOLD,0xFACC15) { void set(Style s) { s.accent=Accent.GOLD; s.worldEnter=Enter.FADE; } },
        SWEETS("Permen",Lettering.HAND,Effect.CANDY,0xF472B6) {
            void set(Style s) { s.accent=Accent.PINK; s.cardStyle=Card.POSTER; s.worldLayout=Layout.WORDS; s.worldEnter=Enter.POP; s.lyricsAnim=Change.POP; }
        },
        STATIC("Statis",Lettering.PIXEL,Effect.GLITCH,0xF4F5F7) {
            void set(Style s) {
                s.uppercase=true; s.cardStyle=Card.COMPACT; s.progressStyle=Progress.SEGMENTS; s.worldEnter=Enter.TYPE; s.worldExit=Exit.SHRINK;
            }
        },
        HAUNTED("Angker",Lettering.ELEGANT,Effect.GHOST,0x60A5FA) {
            void set(Style s) {
                s.cardStyle=Card.MINIMAL; s.lyricsAnim=Change.FADE; s.lyricsColor=s.worldColor=Accent.BLUE; s.worldLayout=Layout.DEPTH;
                s.worldEnter=Enter.FADE; s.worldExit=Exit.FADE;
            }
        };
        private final String label;
        final Lettering font;
        final Effect effect;
        final int rgb;
        Look(String label,Lettering font,Effect effect,int rgb) { this.label=label; this.font=font; this.effect=effect; this.rgb=rgb; }
        public String label() { return label; }
        abstract void set(Style style);

        /** Places, sizes and distances stay as they are. */
        Style on(Style base) {
            Style s=base.copy(), plain=new Style();
            s.cardStyle=plain.cardStyle; s.accent=plain.accent; s.progressStyle=plain.progressStyle; s.uppercase=false; s.boldActive=false;
            s.lyricsAnim=plain.lyricsAnim; s.lyricsBackground=true; s.lyricsColor=plain.lyricsColor; s.worldColor=plain.worldColor;
            s.worldLayout=plain.worldLayout; s.worldEnter=plain.worldEnter; s.worldExit=plain.worldExit; s.worldShape=plain.worldShape;
            s.lyricsFont=s.worldFont=font;
            s.lyricsFx=s.worldEffect=effect;
            set(s);
            return s;
        }
        /** Always the same look for the same song. */
        static Look of(String song) { return values()[1+Math.floorMod(song.hashCode()*31+7,values().length-1)]; }
    }

    static Style surprise(Style base,Random random) {
        Style s=Look.PLAIN.on(base);
        s.lyricsFont=s.worldFont=pick(Lettering.values(),random);
        s.lyricsFx=s.worldEffect=pick(Effect.values(),random);
        s.lyricsColor=s.worldColor=pick(Accent.values(),random);
        s.accent=pick(Accent.values(),random);
        s.cardStyle=pick(Card.values(),random);
        s.progressStyle=pick(Progress.values(),random);
        s.lyricsAnim=pick(Change.values(),random);
        s.worldLayout=pick(Layout.values(),random);
        s.worldEnter=pick(Enter.values(),random);
        s.worldExit=pick(Exit.values(),random);
        s.uppercase=random.nextInt(4)==0;
        return s;
    }
    private static <T> T pick(T[] values,Random random) { return values[random.nextInt(values.length)]; }

    // Settings file ------------------------------------------------------------

    /** The style in use, the profiles, and the style from before a ready look was tried. */
    static final class Store {
        private record Saved(JsonObject style,Map<String,String> profiles,String before) {}
        private final Path file;
        Style style=new Style();
        final Map<String,String> profiles=new LinkedHashMap<>();
        String before;
        private boolean readable=true;
        private String written="";
        private long saveAt;
        final boolean fresh;

        Store(Path config) {
            file=config.resolve("otwmusic-style.json");
            fresh=!Files.exists(file);
            if (fresh) return;
            try {
                Saved saved=GSON.fromJson(Files.readString(file),Saved.class);
                if (saved.style!=null) {
                    style=read(saved.style);
                    // Written before there was light around the words. Whoever still had the old defaults gets the new ones.
                    if (!saved.style.has("worldLight") && style.worldEnter==Enter.TYPE && style.worldExit==Exit.DRIFT) {
                        style.worldEnter=Enter.FOCUS; style.worldExit=Exit.LIGHT;
                    }
                }
                if (saved.profiles!=null) saved.profiles.forEach((name,code)->{ if (name!=null && code!=null) profiles.put(name,code); });
                before=saved.before;
                written=text();
            } catch (IOException | RuntimeException e) { readable=false; } // keep the file for the user to repair
        }
        private String text() { return GSON.toJson(new Saved(style.json(),profiles,before)); }

        /** Called every tick. Sliders change a value many times a second, so writing waits for a pause. */
        void poll(boolean now) {
            if (!readable) return;
            long time=System.currentTimeMillis();
            if (!now && time<saveAt) return;
            saveAt=time+2000;
            String text=text();
            if (text.equals(written)) return;
            written=text;
            try {
                Path tmp=file.resolveSibling(file.getFileName()+".tmp");
                Files.writeString(tmp,text);
                Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) { readable=false; }
        }

        void look(Style next) {
            if (before==null) before=style.code();
            style=next;
        }
        /** Swaps back, once. */
        void undo() {
            Style old=before==null?null:style.with(before);
            before=null;
            if (old!=null) style=old;
        }
        void keep() {
            int n=1;
            while (profiles.containsKey("Profil "+n)) n++;
            profiles.put("Profil "+n,style.code());
        }
        boolean paste(String code) {
            Style next=style.with(code);
            if (next!=null) look(next);
            return next!=null;
        }

        Path rival() { return file.resolveSibling("lyricsplus.json"); }
        /** Reads the settings of LyricsPlus. Its shapes are separate switches there. */
        boolean adopt() {
            try {
                JsonObject theirs=JsonParser.parseString(Files.readString(rival())).getAsJsonObject();
                JsonObject mine=style.json();
                for (String key:theirs.keySet()) if (mine.has(key)) mine.add(key,theirs.get(key));
                String[][] switches={{"xGiant","GIANT"},{"xRing","RING"},{"xSpin","SPIN"},{"xLand","LAND"},{"xShoot","SHOOT"},{"xRain","RAIN"}};
                mine.addProperty("worldShape","NORMAL");
                for (String[] pair:switches) if (on(theirs,pair[0])) mine.addProperty("worldShape",pair[1]);
                String[][] extras={{"xEcho","worldEcho"},{"xCrumble","worldCrumble"},{"xTrail","worldTrail"},{"xDodge","worldDodge"}};
                for (String[] pair:extras) mine.addProperty(pair[1],on(theirs,pair[0]));
                corner(theirs,mine);
                if (theirs.has("toastX") && theirs.get("toastX").getAsFloat()<0) mine.addProperty("toastX",.5f); // means automatic
                Style next=read(mine);
                if (before==null) before=style.code();
                style=next;
                return true;
            } catch (IOException | RuntimeException e) { return false; }
        }
        private static boolean on(JsonObject json,String key) {
            return json.has(key) && json.get(key).isJsonPrimitive() && json.get(key).getAsBoolean();
        }
        private static void corner(JsonObject theirs,JsonObject mine) {
            String anchor=theirs.has("cardAnchor") ? theirs.get("cardAnchor").getAsString() : "";
            if (anchor.isEmpty() || anchor.equals("CUSTOM")) return;
            mine.addProperty("cardX",anchor.contains("LEFT")?0:anchor.contains("RIGHT")?1:.5f);
            mine.addProperty("cardY",anchor.contains("TOP")?0:anchor.contains("BOTTOM")?1:.5f);
        }
    }
}
