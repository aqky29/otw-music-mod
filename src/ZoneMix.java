package otw.music;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Only the digest is part of the public zone. The private key stays scoped to a player and backend. */
record ZoneMix(String owner,int volume,Map<String,Correction> songs) {
    record Correction(String source,Long alternative,String paste,Long offset) {
        boolean sameWords(Correction other) {
            return Objects.equals(source,other.source) && Objects.equals(alternative,other.alternative)
                && Objects.equals(paste,other.paste);
        }
    }
    static final Correction EMPTY=new Correction(null,null,null,null);
    Correction forSong(String key) { return songs==null ? EMPTY : songs.getOrDefault(key,EMPTY); }
    static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    static String key(Path preferences,String address,boolean create) throws IOException {
        Path file=preferences.resolveSibling(preferences.getFileName()+"."+digest(address).substring(0,24)+".zone-key");
        if (!Files.exists(file)) {
            if (!create) return null;
            byte[] secret=new byte[32];
            new SecureRandom().nextBytes(secret);
            Files.writeString(file,HexFormat.of().formatHex(secret),StandardOpenOption.CREATE_NEW);
        }
        String key=Files.readString(file).strip();
        if (!key.matches("[0-9a-f]{64}")) throw new IOException("Invalid zone key");
        return key;
    }
}
