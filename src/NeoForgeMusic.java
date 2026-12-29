package otw.music;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value="otwmusic",dist=Dist.CLIENT)
public final class NeoForgeMusic {
    public NeoForgeMusic(IEventBus modBus) {
        Path config=FMLPaths.CONFIGDIR.get();
        Music music=register(NeoForge.EVENT_BUS, config);
        music.updater=new AutoUpdater(true,ModList.get().getModFileById("otwmusic").getFile().getFilePath(),config);
        music.rival=ModList.get().isLoaded("lyricsplus");
        keys(modBus,music);
    }
    static void keys(IEventBus modBus, Music music) {
        modBus.addListener(RegisterKeyMappingsEvent.class,event->{
            var category=new KeyMapping.Category(Keys.category());
            event.registerCategory(category);
            music.keys.create(category).forEach(event::register);
        });
    }

    static Music register(IEventBus bus, Path config) {
        Music music=new Music(config);
        bus.addListener(RegisterClientCommandsEvent.class,event->music.registerCommands(event.getDispatcher()));
        bus.addListener(ClientTickEvent.Post.class,event->music.tick(Minecraft.getInstance()));
        bus.addListener(SubmitCustomGeometryEvent.class,event->music.lyricsHud.world.render(
            event.getLevelRenderState().cameraRenderState,event.getPoseStack(),event.getSubmitNodeCollector()));
        bus.addListener(ExtractLevelRenderStateEvent.class,event->music.lyricsHud.release());
        // NeoForge 26.4 renamed RenderGuiEvent to RenderHudEvent.
        try {
            String pkg="net.neoforged.neoforge.client.event.";
            Class<?> post;
            try { post=Class.forName(pkg+"RenderHudEvent$Post"); }
            catch(ClassNotFoundException old) { post=Class.forName(pkg+"RenderGuiEvent$Post"); }
            var graphics=MethodHandles.publicLookup().findVirtual(post,"getGuiGraphics",
                MethodType.methodType(GuiGraphicsExtractor.class));
            bus.addListener(post.asSubclass(Event.class),event->{
                try { music.lyricsHud.render((GuiGraphicsExtractor)graphics.invoke(event)); }
                catch(Throwable failure) { throw new IllegalStateException("OTW Music HUD",failure); }
            });
            // Everything that says something about the player goes while the lyrics fill the screen. Messages stay.
            Class<?> layer;
            try { layer=Class.forName(pkg+"RenderHudLayerEvent$Pre"); }
            catch(ClassNotFoundException old) { layer=Class.forName(pkg+"RenderGuiLayerEvent$Pre"); }
            var name=MethodHandles.publicLookup().findVirtual(layer,"getName",MethodType.methodType(Identifier.class));
            var keep=java.util.Set.of("camera_overlays","sleep_overlay","overlay_message","title","chat","tab_list","subtitle_overlay");
            bus.addListener(layer.asSubclass(Event.class),event->{
                if (!music.lyricsHud.staged) return;
                try {
                    Identifier part=(Identifier)name.invoke(event);
                    if (part.getNamespace().equals("minecraft") && !keep.contains(part.getPath())) ((ICancellableEvent)event).setCanceled(true);
                } catch(Throwable failure) { throw new IllegalStateException("OTW Music HUD",failure); }
            });
        } catch(ReflectiveOperationException e) {
            throw new IllegalStateException("Unsupported NeoForge HUD API",e);
        }
        return music;
    }
}
