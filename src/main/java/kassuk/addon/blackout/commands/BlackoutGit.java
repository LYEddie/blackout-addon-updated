package kassuk.addon.blackout.commands;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import meteordevelopment.meteorclient.commands.Command;
import net.minecraft.commands.suggestions.SuggestionContext;

import static com.mojang.brigadier.Command.SINGLE_SUCCESS;

/**
 * @author KassuK
 */

public class BlackoutGit extends Command {
    public BlackoutGit() {
        super("blackoutinfo", "Gives the Blackout GitHub");
    }

    @Override
    public void build(LiteralArgumentBuilder<SuggestionContext> builder) {
        builder.executes(context -> {
            info("https://github.com/KassuK1/BlackOut");
            return SINGLE_SUCCESS;
        });
    }
}
