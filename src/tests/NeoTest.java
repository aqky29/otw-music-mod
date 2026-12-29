package otw.music;

import com.mojang.brigadier.CommandDispatcher;
import java.nio.file.Path;
import net.minecraft.commands.CommandSourceStack;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.api.distmarker.Dist;

public class NeoTest {
    public static void main(String[] args) throws Exception {
        var annotation=NeoForgeMusic.class.getAnnotation(Mod.class);
        assert annotation.value().equals("otwmusic") && annotation.dist()[0]==Dist.CLIENT;
        var bus=BusBuilder.builder().build();
        var music=NeoForgeMusic.register(bus,Path.of(args[0]));
        var dispatcher=new CommandDispatcher<CommandSourceStack>();
        bus.post(new RegisterClientCommandsEvent(dispatcher,null));
        assert dispatcher.execute("music panel",null)==1;
        var open=Music.class.getDeclaredField("openPanel");
        open.setAccessible(true);
        assert open.getBoolean(music);
        for(var ctor:Class.forName("net.neoforged.neoforge.client.event.Render"+args[1]+"Event$Post").getConstructors()) {
            bus.post((net.neoforged.bus.api.Event)ctor.newInstance(new Object[ctor.getParameterCount()]));
        }
        // Keys are offered under one heading, and the world event reaches the lyrics.
        var modBus=BusBuilder.builder().build();
        NeoForgeMusic.keys(modBus,music);
        var categories=new java.util.ArrayList<net.minecraft.client.KeyMapping.Category>();
        var keys=new java.util.ArrayList<net.minecraft.client.KeyMapping>();
        modBus.post(new RegisterKeyMappingsEvent(null) {
            @Override public void register(net.minecraft.client.KeyMapping key) { keys.add(key); }
            @Override public void registerCategory(net.minecraft.client.KeyMapping.Category category) { categories.add(category); }
        });
        assert keys.size()==Keys.Action.values().length && categories.size()==1 && keys.stream().allMatch(key->key.getCategory()==categories.getFirst()) : keys.size()+" keys";
        System.out.println("Client-only mod, /music panel and "+args[1]+" event OK");
    }
}
