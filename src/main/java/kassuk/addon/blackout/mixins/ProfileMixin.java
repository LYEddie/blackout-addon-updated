package kassuk.addon.blackout.mixins;

import kassuk.addon.blackout.utils.meteor.GlobalSettingsConfig;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.systems.profiles.Profile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.io.File;

/** Meteor's Modules profile option also captures the addon tab's separate System. */
@Mixin(value = Profile.class, remap = false)
public abstract class ProfileMixin {

    @Shadow public Setting<Boolean> modules;
    @Shadow protected abstract File getFile(); // was getSafeFile at some point of 1.21.11

    @Inject(method = "save", at = @At("TAIL"))
    private void blackoutAddon$saveTabSettings(CallbackInfo callback) {
        if (!modules.get()) return;
        File folder = getFile();
        GlobalSettingsConfig config = GlobalSettingsConfig.get();
        if (folder != null && config != null) config.save(folder);
    }

    @Inject(method = "load", at = @At("HEAD"))
    private void blackoutAddon$loadTabSettings(CallbackInfo callback) {
        if (!modules.get()) return;
        File folder = getFile();
        GlobalSettingsConfig config = GlobalSettingsConfig.get();
        if (folder == null || config == null || config.getFile() == null) return;
        if (!new File(folder, config.getFile().getName()).isFile()) return;
        config.load(folder);
        config.save();
    }
}