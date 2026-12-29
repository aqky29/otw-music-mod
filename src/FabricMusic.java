package otw.music;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.resources.Identifier;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;

public final class FabricMusic implements ClientModInitializer {
    @Override public void onInitializeClient() {
        var loader=FabricLoader.getInstance();
        Music music=new Music(loader.getConfigDir());
        music.updater=new AutoUpdater(false,loader.getModContainer("otwmusic").orElseThrow()
            .getOrigin().getPaths().getFirst(),loader.getConfigDir());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher,context)->music.registerCommands(dispatcher));
        ClientTickEvents.END_CLIENT_TICK.register(music::tick);
        registerHud(music);
        music.rival=loader.isModLoaded("lyricsplus");
        music.keys.create(KeyMapping.Category.register(Keys.category())).forEach(KeyMappingHelper::registerKeyMapping);
        try { registerWorld(music); }
        catch (ReflectiveOperationException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("OTW Music").warn("Lirik 3D tidak tersedia di versi Fabric API ini",e);
        }
    }

    /** The parameter of the event has another type in the Fabric API for 26.3 than in the one for 26.4. */
    private void registerWorld(Music music) throws ReflectiveOperationException {
        Class<?> context=LevelRenderEvents.CollectSubmits.class.getMethods()[0].getParameterTypes()[0];
        var state=context.getMethod("levelState");
        var submits=context.getMethod("submitNodeCollector");
        var pose=context.getMethod("poseStack");
        LevelRenderEvents.COLLECT_SUBMITS.register((LevelRenderEvents.CollectSubmits)Proxy.newProxyInstance(
            LevelRenderEvents.CollectSubmits.class.getClassLoader(),new Class<?>[]{LevelRenderEvents.CollectSubmits.class},
            (proxy,method,args)->{
                if (method.getDeclaringClass()==Object.class) return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy==args[0];
                    default -> "OTW Music lyrics";
                };
                music.lyricsHud.world.render(((LevelRenderState)state.invoke(args[0])).cameraRenderState,
                    (PoseStack)pose.invoke(args[0]),(SubmitNodeCollector)submits.invoke(args[0]));
                return null;
            }));
    }

    private void registerHud(Music music) {
        // Supports both MC 26.3 (2-arg HudElement) and MC 26.4 (1-arg HudElement)
        // Everything that says something about the player goes while the lyrics fill the screen. Messages stay.
        for (Identifier part:List.of(VanillaHudElements.CROSSHAIR,VanillaHudElements.HOTBAR,VanillaHudElements.ARMOR_BAR,VanillaHudElements.HEALTH_BAR,
                VanillaHudElements.FOOD_BAR,VanillaHudElements.AIR_BAR,VanillaHudElements.MOUNT_HEALTH,VanillaHudElements.INFO_BAR,VanillaHudElements.EXPERIENCE_LEVEL,
                VanillaHudElements.INFO_BAR_FOREGROUND,VanillaHudElements.HELD_ITEM_TOOLTIP,VanillaHudElements.SPECTATOR_MENU,VanillaHudElements.SPECTATOR_TOOLTIP,
                VanillaHudElements.MOB_EFFECTS,VanillaHudElements.BOSS_BAR,VanillaHudElements.SCOREBOARD))
            HudElementRegistry.replaceElement(part,old->(HudElement)Proxy.newProxyInstance(HudElement.class.getClassLoader(),new Class<?>[]{HudElement.class},
                (proxy,method,args)->{
                    if (music.lyricsHud.staged && method.getName().equals("extractRenderState")) return null;
                    try { return method.invoke(old,args); }
                    catch (InvocationTargetException e) { throw e.getCause(); }
                }));
        LevelExtractionEvents.END_EXTRACTION.register(context->music.lyricsHud.release());
        HudElement element = (HudElement) Proxy.newProxyInstance(
            HudElement.class.getClassLoader(),
            new Class<?>[]{HudElement.class},
            (proxy, method, args) -> {
                if (args != null && args.length >= 1 && args[0] instanceof GuiGraphicsExtractor g) {
                    music.lyricsHud.render(g);
                }
                return null;
            }
        );
        HudElementRegistry.addLast(
            Identifier.fromNamespaceAndPath("otwmusic", "lyrics"),
            element
        );
    }

}
