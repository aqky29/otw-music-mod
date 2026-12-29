package otw.music.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import otw.music.Cinematic;

/** Vanilla recomputes all three fields each frame. Never change the player or camera entity. */
@Mixin(value=Camera.class,remap=false)
abstract class CameraMixin {
    @Shadow private boolean detached;
    @Shadow protected abstract void setRotation(float yaw,float pitch);
    @Shadow protected abstract void setPosition(Vec3 pos);

    @Inject(method="alignWithEntity",at=@At("TAIL"))
    private void otw$position(float partial,CallbackInfo ci) {
        var pose=Cinematic.view((Camera)(Object)this);
        if (pose==null) return;
        detached=true;
        setPosition(pose.position());
        setRotation(pose.yaw(),pose.pitch());
    }

    @Inject(method="calculateFov",at=@At("RETURN"),cancellable=true)
    private void otw$zoom(float partial,CallbackInfoReturnable<Float> ci) {
        float fov=ci.getReturnValue();
        float framed=Cinematic.fov((Camera)(Object)this,fov);
        if (framed!=fov) ci.setReturnValue(framed);
    }
}
