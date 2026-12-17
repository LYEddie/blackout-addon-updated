package kassuk.addon.blackout.modules.impl;

import kassuk.addon.blackout.BlackOut;
import kassuk.addon.blackout.modules.BlackOutModule;
import kassuk.addon.blackout.enums.RotationType;
import kassuk.addon.blackout.enums.SwingHand;
import kassuk.addon.blackout.managers.Managers;
import kassuk.addon.blackout.utils.BOInvUtils;
import kassuk.addon.blackout.utils.OLEPOSSUtils;
import kassuk.addon.blackout.utils.PlaceData;
import kassuk.addon.blackout.utils.SettingUtils;
import kassuk.addon.blackout.utils.meteor.BODamageUtils;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.utils.entity.EntityUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import kassuk.addon.blackout.utils.meteor.GlobalSettingsConfig;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * @author OLEPOSSU
 */

public class AnchorAuraPlus extends BlackOutModule {
    public AnchorAuraPlus() {
        super(BlackOut.BLACKOUT, "anchor-aura+", "Automatically destroys people using anchors.");
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgDamage = settings.createGroup("Damage");
    private final SettingGroup sgRender = settings.createGroup("Render");
    private final SettingGroup sgOptimization = settings.createGroup("Optimization");
    private final Setting<Boolean> optimizedCalculation = optimization("optimized-calculation", "Uses current targets, cheap candidate filters and a time budget. Stops calculating while paused.");
    private final Setting<Boolean> correctedDamage = optimization("corrected-damage", "Corrects resistance and peaceful difficulty in this module's damage estimates.");
    private final Setting<Boolean> safeInventory = optimization("safe-inventory-switch", "Uses inventory-aware slot swaps and restores the original slots.");
    private final Setting<Boolean> reconcileAnchors = optimization("reconcile-anchors", "Keeps instant prediction, but reconciles it with server block updates.");
    private final Setting<Boolean> safeDetonation = optimization("safe-detonation", "Checks the dimension and uses the main hand with no offhand glowstone interference.");
    private final Setting<Boolean> revalidateActions = optimization("revalidate-actions", "Rechecks range, placement and damage before placing or detonating.");
    private final Setting<Boolean> accurateFacing = optimization("accurate-facing", "Measures interaction faces from the block center.");
    private final Setting<Boolean> resetState = optimization("reset-state", "Clears calculations, predictions and timers when toggled or changing worlds.");
    private final Setting<Double> calculationBudget = sgOptimization.add(new DoubleSetting.Builder()
        .name("calculation-budget-ms").description("Time budget per calculation callback; one candidate may exceed it.")
        .defaultValue(1).range(0.1, 5).sliderRange(0.1, 5).visible(optimizedCalculation::get).build());

    private Setting<Boolean> optimization(String name, String description) {
        return sgOptimization.add(new BoolSetting.Builder().name(name).description(description).defaultValue(true).build());
    }

    //--------------------General--------------------//
    private final Setting<Boolean> pauseEat = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-eat")
        .description("Pauses when you are eating.")
        .defaultValue(true)
        .build()
    );
    private final Setting<SwitchMode> switchMode = sgGeneral.add(new EnumSetting.Builder<SwitchMode>()
        .name("switch-mode")
        .description("Switching method. Silent is the most reliable but doesn't work everywhere.")
        .defaultValue(SwitchMode.Silent)
        .build()
    );
    private final Setting<LogicMode> logicMode = sgGeneral.add(new EnumSetting.Builder<LogicMode>()
        .name("logic-mode")
        .description("Logic for bullying kids.")
        .defaultValue(LogicMode.BreakPlace)
        .build()
    );
    private final Setting<Double> speed = sgGeneral.add(new DoubleSetting.Builder()
        .name("speed")
        .description("How many anchors should be blown every second.")
        .defaultValue(2)
        .min(0)
        .sliderRange(0, 20)
        .build()
    );

    //--------------------Damage--------------------//
    private final Setting<Double> minDmg = sgDamage.add(new DoubleSetting.Builder()
        .name("min-damage")
        .description("Minimum damage required to place.")
        .defaultValue(8)
        .min(0)
        .sliderRange(0, 20)
        .build()
    );
    private final Setting<Double> maxDmg = sgDamage.add(new DoubleSetting.Builder()
        .name("max-damage")
        .description("Maximum damage to self.")
        .defaultValue(6)
        .min(0)
        .sliderRange(0, 20)
        .build()
    );
    private final Setting<Double> minRatio = sgDamage.add(new DoubleSetting.Builder()
        .name("min-damage-ratio")
        .description("Damage ratio between enemy damage and self damage (enemy / self).")
        .defaultValue(2)
        .min(0)
        .sliderRange(0, 10)
        .build()
    );

    //--------------------Render--------------------//
    private final Setting<Boolean> placeSwing = sgRender.add(new BoolSetting.Builder()
        .name("place-swing")
        .description("Renders swing animation when placing a block.")
        .defaultValue(true)
        .build()
    );
    private final Setting<SwingHand> placeHand = sgRender.add(new EnumSetting.Builder<SwingHand>()
        .name("place-hand")
        .description("Which hand should be swung.")
        .defaultValue(SwingHand.RealHand)
        .visible(placeSwing::get)
        .build()
    );
    private final Setting<Boolean> interactSwing = sgRender.add(new BoolSetting.Builder()
        .name("interact-swing")
        .description("Renders swing animation when interacting with a block.")
        .defaultValue(true)
        .build()
    );
    private final Setting<SwingHand> interactHand = sgRender.add(new EnumSetting.Builder<SwingHand>()
        .name("interact-hand")
        .description("Which hand should be swung.")
        .defaultValue(SwingHand.RealHand)
        .visible(interactSwing::get)
        .build()
    );
    public final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("Which parts should be renderer.")
        .defaultValue(ShapeMode.Both)
        .build()
    );
    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .description("Line color of rendered stuff")
        .defaultValue(new SettingColor(255, 0, 0, 255))
        .build()
    );
    public final Setting<SettingColor> color = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .description("Side color of rendered stuff")
        .defaultValue(new SettingColor(255, 0, 0, 50))
        .build()
    );

    private BlockPos[] blocks = new BlockPos[]{};
    private int lastIndex = 0;
    private int length = 0;
    private long tickTime = -1;
    private double bestDmg = -1;
    private long lastTime = 0;

    private BlockPos placePos = null;
    private PlaceData placeData = null;
    private BlockPos calcPos = null;
    private PlaceData calcData = null;
    private BlockPos renderPos = null;
    private List<Player> targets = new ArrayList<>();
    private final Map<BlockPos, Anchor> anchors = new HashMap<>();
    private AbstractContainerMenu swapHandler;
    private int swappedSlot = -1;
    private int swappedButton;
    private Object calculationWorld;
    private boolean previousOptimized;

    double timer = 0;

    @Override
    public void onActivate() {
        if (resetState.get()) clearState();
    }

    @Override
    public void onDeactivate() {
        if (resetState.get()) clearState();
    }

    private void clearState() {
        blocks = new BlockPos[0];
        length = lastIndex = 0;
        tickTime = -1;
        bestDmg = -1;
        calcPos = placePos = renderPos = null;
        calcData = placeData = null;
        targets = new ArrayList<>();
        anchors.clear();
        lastTime = System.currentTimeMillis();
        timer = 0;
        calculationWorld = mc.level;
        swappedSlot = -1;
        swapHandler = null;
    }

    private boolean prepareCalculation() {
        if (resetState.get() && calculationWorld != mc.level) clearState();
        if (optimizedCalculation.get() != previousOptimized) {
            // Candidate indexes cannot be shared between the two scheduling strategies.
            blocks = new BlockPos[0];
            length = lastIndex = 0;
            tickTime = -1;
            calcPos = placePos = renderPos = null;
            calcData = placeData = null;
            previousOptimized = optimizedCalculation.get();
        }
        return mc.player != null && mc.level != null;
    }

    private void optimizedTick() {
        if (!pauseCheck() || (safeDetonation.get() && mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.RESPAWN_ANCHOR_WORKS, placePos == null ? mc.player.blockPosition() : placePos))) {
            blocks = new BlockPos[0];
            length = lastIndex = 0;
            calcPos = placePos = renderPos = null;
            calcData = placeData = null;
            return;
        }
        calculateOptimized();
        if (lastIndex < length) return;
        renderPos = placePos = calcPos;
        placeData = calcData;
        updateTargets();
        targets.removeIf(player -> !player.isAlive() || player.isRemoved());
        blocks = targets.isEmpty() ? new BlockPos[0] : getBlocksOptimized();
        length = blocks.length;
        lastIndex = 0;
        bestDmg = -1;
        calcPos = null;
        calcData = null;
        tickTime = System.currentTimeMillis();
    }

    private BlockPos[] getBlocksOptimized() {
        List<BlockPos> result = new ArrayList<>();
        BlockPos origin = BlockPos.containing(mc.player.getEyePosition());
        int radius = (int) Math.ceil(Math.max(SettingUtils.getPlaceRange(), SettingUtils.getPlaceWallsRange()));
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    cursor.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    if (!inRangeToTargets(cursor)) continue;
                    BlockState state = mc.level.getBlockState(cursor);
                    if (!state.canBeReplaced() && !state.is(Blocks.RESPAWN_ANCHOR)) continue;
                    boolean inRange = SettingUtils.getPlaceRange() == SettingUtils.getPlaceWallsRange()
                        ? SettingUtils.inPlaceRangeNoTrace(cursor) : SettingUtils.inPlaceRange(cursor);
                    if (inRange) result.add(cursor.immutable());
                }
            }
        }
        return result.toArray(new BlockPos[0]);
    }

    private void calculateOptimized() {
        if (!pauseCheck()) return;
        long deadline = System.nanoTime() + (long) (calculationBudget.get() * 1_000_000);
        while (lastIndex < length) {
            BlockPos pos = blocks[lastIndex++];
            BlockState state = mc.level.getBlockState(pos);
            boolean anchor = state.is(Blocks.RESPAWN_ANCHOR);
            if ((anchor || state.canBeReplaced()) && inRangeToTargets(pos)) {
                PlaceData data = anchor ? interactionData(pos) : SettingUtils.getPlaceData(pos);
                if (data.valid() && (anchor || !occupied(pos))) {
                    double damage = getDmg(pos);
                    if (damage >= bestDmg && damage >= minDmg.get()) {
                        double self = damage(mc.player, pos, false);
                        if (dmgCheck(damage, self)) {
                            bestDmg = damage;
                            calcPos = pos;
                            calcData = data;
                        }
                    }
                }
            }
            if (System.nanoTime() >= deadline) break;
        }
    }

    private boolean occupied(BlockPos pos) {
        return EntityUtils.intersectsWithEntity(new AABB(pos), entity -> !(entity instanceof ItemEntity));
    }

    private double damage(Player player, BlockPos pos, boolean ignoreTerrain) {
        return correctedDamage.get()
            ? BODamageUtils.correctedAnchorDamage(player, player.getBoundingBox(), Vec3.atCenterOf(pos), pos, ignoreTerrain)
            : BODamageUtils.anchorDamage(player, player.getBoundingBox(), Vec3.atCenterOf(pos), pos, ignoreTerrain);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    private void onTickPre(TickEvent.Post event) {
        if (!prepareCalculation()) return;
        if (optimizedCalculation.get()) {
            optimizedTick();
            return;
        }
        calculate(length - 1);
        renderPos = calcPos;
        placePos = calcPos;
        placeData = calcData;

        blocks = getBlocks(mc.player.getEyePosition(), Math.max(SettingUtils.getPlaceRange(), SettingUtils.getPlaceWallsRange()));

        // Reset stuff
        tickTime = System.currentTimeMillis();
        length = blocks.length;
        lastIndex = 0;
        bestDmg = -1;
        calcPos = null;
        calcData = null;

        updateTargets();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    private void onRender(Render3DEvent event) {
        if (!prepareCalculation()) return;
        double delta = (System.currentTimeMillis() - lastTime) / 1000f;
        timer += delta;
        lastTime = System.currentTimeMillis();
        if (tickTime < 0 || mc.player == null || mc.level == null) {
            return;
        }

        if (pauseCheck()) {
            update();
        }

        List<BlockPos> toRemove = new ArrayList<>();
        anchors.forEach((pos, anchor) -> {
            if (System.currentTimeMillis() - anchor.time > 500) {
                toRemove.add(pos);
            }
        });
        toRemove.forEach(anchors::remove);

        int index = Math.min((int) Math.ceil((System.currentTimeMillis() - tickTime) / 50f * length), length - 1);
        if (optimizedCalculation.get()) calculateOptimized();
        else calculate(index);

        if (renderPos != null && pauseCheck()) {
            event.renderer.box(renderPos, color.get(), lineColor.get(), shapeMode.get(), 0);
        }

    }

    private boolean pauseCheck() {
        return !pauseEat.get() || !mc.player.isUsingItem();
    }

    private void calculate(int index) {
        BlockPos pos;

        double dmg;
        double self;
        for (int i = lastIndex; i < index; i++) {
            pos = blocks[i];

            dmg = getDmg(pos);
            self = damage(mc.player, pos, false);

            if (!dmgCheck(dmg, self)) {
                continue;
            }

            PlaceData data = SettingUtils.getPlaceData(pos);

            if (!data.valid()) {
                continue;
            }

            if (EntityUtils.intersectsWithEntity(new AABB(pos), entity -> !(entity instanceof ItemEntity))) {
                continue;
            }

            calcData = data;
            calcPos = pos;
            bestDmg = dmg;
        }
        lastIndex = index;
    }

    private void updateTargets() {
        List<Player> players = new ArrayList<>();
        double closestDist = 1000;
        Player closest;
        double dist;
        for (int i = 3; i > 0; i--) {

            closest = null;
            for (Player player : mc.level.players()) {
                if (optimizedCalculation.get() && (!player.isAlive() || player.isRemoved())) continue;
                if (players.contains(player) || Friends.get().isFriend(player) || player == mc.player) {
                    continue;
                }

                dist = player.distanceTo(mc.player);

                if (dist > 15) {
                    continue;
                }

                if (closest == null || dist < closestDist) {
                    closestDist = dist;
                    closest = player;
                }
            }
            if (closest != null) {
                players.add(closest);
            }
        }
        targets = players;
    }

    private BlockPos[] getBlocks(Vec3 middle, double radius) {
        ArrayList<BlockPos> result = new ArrayList<>();
        int i = (int) Math.ceil(radius);
        BlockPos pos;

        for (int x = -i; x <= i; x++) {
            for (int y = -i; y <= i; y++) {
                for (int z = -i; z <= i; z++) {
                    pos = new BlockPos((int) (Math.floor(middle.x) + x), (int) (Math.floor(middle.y) + y), (int) (Math.floor(middle.z) + z));

                    if (!OLEPOSSUtils.replaceable(pos) && !(mc.level.getBlockState(pos).getBlock() == Blocks.RESPAWN_ANCHOR)) {
                        continue;
                    }

                    if (!inRangeToTargets(pos)) {
                        continue;
                    }

                    if (!SettingUtils.inPlaceRange(pos)) {
                        continue;
                    }

                    result.add(pos);
                }
            }
        }
        return result.toArray(new BlockPos[0]);
    }

    private boolean inRangeToTargets(BlockPos pos) {
        for (Player target : targets) {
            if (optimizedCalculation.get()) {
                double dx = target.getX() - pos.getX() - 0.5;
                double dy = target.getY() + 0.5 - pos.getY();
                double dz = target.getZ() - pos.getZ() - 0.5;
                if (dx * dx + dy * dy + dz * dz < 3.5 * 3.5) return true;
                continue;
            }
            if (target.position().add(0, 1, 0).distanceTo(Vec3.atCenterOf(pos)) < 3.5) return true;
        }
        return false;
    }

    private void update() {
        if (placePos == null || placeData == null || !placeData.valid()) return;
        if (safeDetonation.get() && mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.RESPAWN_ANCHOR_WORKS, placePos == null ? mc.player.blockPosition() : placePos)) return;

        Anchor anchor = getAnchor(placePos);
        if (revalidateActions.get()) {
            if (!SettingUtils.inPlaceRange(placePos)) return;
            if (anchor.state == AnchorState.Air) {
                if (!mc.level.getBlockState(placePos).canBeReplaced() || occupied(placePos)) return;
                placeData = SettingUtils.getPlaceData(placePos);
                if (!placeData.valid()) return;
            }
            if (anchor.state != AnchorState.Anchor) {
                double enemy = getDmg(placePos);
                double self = damage(mc.player, placePos, false);
                if (enemy < minDmg.get() || self > maxDmg.get() || !(enemy / self >= minRatio.get())) return;
            }
        }

        if (logicMode.get() == LogicMode.PlaceBreak) {
            switch (anchor.state) {
                case Anchor -> {
                    if (chargeUpdate(placePos)) {
                        Anchor a = new Anchor(AnchorState.Loaded, anchor.charges + 1, System.currentTimeMillis());

                        anchors.remove(placePos);
                        anchors.put(placePos, a);
                    }
                }
                case Loaded -> {
                    if (explodeUpdate(placePos)) {
                        anchors.remove(placePos);
                        anchors.put(placePos, new Anchor(AnchorState.Air, 0, System.currentTimeMillis()));
                    }
                }
                case Air -> {
                    if (timer <= 1 / speed.get()) {
                        return;
                    }

                    if (placeUpdate()) {
                        anchors.remove(placePos);
                        anchors.put(placePos, new Anchor(AnchorState.Anchor, 0, System.currentTimeMillis()));
                        timer = 0;
                    }
                }
            }
        } else {
            switch (anchor.state) {
                case Air -> {
                    if (placeUpdate()) {
                        anchors.remove(placePos);
                        anchors.put(placePos, new Anchor(AnchorState.Anchor, 0, System.currentTimeMillis()));
                    }
                }
                case Anchor -> {
                    if (chargeUpdate(placePos)) {
                        Anchor a = new Anchor(AnchorState.Loaded, anchor.charges + 1, System.currentTimeMillis());

                        anchors.remove(placePos);
                        anchors.put(placePos, a);
                    }
                }
                case Loaded -> {
                    if (timer <= 1 / speed.get()) {
                        return;
                    }

                    if (explodeUpdate(placePos)) {
                        anchors.remove(placePos);
                        anchors.put(placePos, new Anchor(AnchorState.Air, 0, System.currentTimeMillis()));
                        timer = 0;
                    }
                }
            }
        }
    }

    private void place(InteractionHand hand) {
        Vec3 hit = Vec3.atCenterOf(placeData.pos());
        if (accurateFacing.get()) hit = hit.add(placeData.dir().getStepX() * 0.5, placeData.dir().getStepY() * 0.5, placeData.dir().getStepZ() * 0.5);
        placeBlock(hand, hit, placeData.dir(), placeData.pos());

        if (placeSwing.get()) clientSwing(placeHand.get(), hand);
    }

    private Anchor getAnchor(BlockPos pos) {
        if (anchors.containsKey(pos)) {
            return anchors.get(pos);
        }
        BlockState state = mc.level.getBlockState(pos);
        return new Anchor(state.getBlock() == Blocks.RESPAWN_ANCHOR ? state.getValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES) < 1 ? AnchorState.Anchor : AnchorState.Loaded : AnchorState.Air, state.getBlock() == Blocks.RESPAWN_ANCHOR ? state.getValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES) : 0, System.currentTimeMillis());
    }

    @EventHandler
    private void onBlockUpdate(PacketEvent.Receive event) {
        if (!reconcileAnchors.get()) return;
        // Receive callbacks may run on Netty; mutate the prediction map on the client thread.
        if (event.packet instanceof ClientboundBlockUpdatePacket packet) {
            BlockPos pos = packet.getPos().immutable();
            Object world = mc.level;
            BlockState state = packet.getBlockState();
            mc.execute(() -> { if (isActive() && reconcileAnchors.get() && mc.level == world) reconcileAnchor(pos, state); });
        } else if (event.packet instanceof ClientboundSectionBlocksUpdatePacket packet) {
            Map<BlockPos, BlockState> changed = new HashMap<>();
            packet.runUpdates((pos, state) -> changed.put(pos.immutable(), state));
            Object world = mc.level;
            mc.execute(() -> { if (isActive() && reconcileAnchors.get() && mc.level == world) changed.forEach(this::reconcileAnchor); });
        }
    }

    private void reconcileAnchor(BlockPos pos, BlockState state) {
        Anchor prediction = anchors.get(pos);
        if (prediction == null) return;
        if (state.is(Blocks.RESPAWN_ANCHOR)) {
            int charges = state.getValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES);
            // Older placement/charge acknowledgements must not undo a newer prediction.
            if (prediction.state != AnchorState.Air && charges >= prediction.charges) anchors.remove(pos);
        } else if (prediction.state == AnchorState.Air || !state.canBeReplaced()) {
            anchors.remove(pos);
        }
    }

    private Direction interactionDirection(BlockPos pos) {
        if (!accurateFacing.get()) return SettingUtils.getPlaceOnDirection(pos);
        GlobalSettingsConfig config = GlobalSettingsConfig.get();
        Direction best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (Direction dir : Direction.values()) {
            int maxHeight = switch (config.facingMaxHeight.get()) {
                case Old -> 255;
                case New -> 319;
                case Disabled -> 1000;
            };
            if (pos.relative(dir).getY() >= maxHeight) continue;
            if (config.facingUnblocked.get() && !mc.level.getBlockState(pos.relative(dir)).isAir()) continue;
            if (config.facingStrictDir.get() && !OLEPOSSUtils.strictDir(pos, dir)) continue;
            double candidate = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos).add(
                dir.getStepX() * 0.5, dir.getStepY() * 0.5, dir.getStepZ() * 0.5));
            if (candidate < distance) {
                best = dir;
                distance = candidate;
            }
        }
        return best;
    }

    private PlaceData interactionData(BlockPos pos) {
        Direction dir = interactionDirection(pos);
        return new PlaceData(pos, dir, dir != null);
    }

    private int inventorySlotId(int inventoryIndex) {
        for (var slot : mc.player.containerMenu.slots) {
            if (slot.container == mc.player.getInventory() && slot.getContainerSlot() == inventoryIndex) return slot.index;
        }
        return -1;
    }

    private boolean inventorySwitch(int inventoryIndex) {
        if (!safeInventory.get()) return BOInvUtils.invSwitch(inventoryIndex);
        int slotId = inventorySlotId(inventoryIndex);
        int button = Managers.HOLDING.slot;
        if (slotId < 0 || inventoryIndex < 0 || inventoryIndex >= 36 || button < 0 || button > 8 || swappedSlot >= 0) return false;
        swapHandler = mc.player.containerMenu;
        swappedSlot = slotId;
        swappedButton = button;
        mc.gameMode.handleContainerInput(swapHandler.containerId, slotId, button, ContainerInput.SWAP, mc.player);
        return true;
    }

    private void inventorySwapBack() {
        if (!safeInventory.get()) {
            BOInvUtils.swapBack();
            return;
        }
        if (swappedSlot >= 0 && swapHandler == mc.player.containerMenu) {
            mc.gameMode.handleContainerInput(swapHandler.containerId, swappedSlot, swappedButton, ContainerInput.SWAP, mc.player);
        }
        swappedSlot = -1;
        swapHandler = null;
    }

    private boolean placeUpdate() {
        InteractionHand hand = Managers.HOLDING.isHolding(Items.RESPAWN_ANCHOR) ? InteractionHand.MAIN_HAND : mc.player.getOffhandItem().getItem() == Items.RESPAWN_ANCHOR ? InteractionHand.OFF_HAND : null;

        boolean switched = hand != null;

        if (!switched) {
            switch (switchMode.get()) {
                case Silent, Normal -> {
                    FindItemResult result = InvUtils.findInHotbar(Items.RESPAWN_ANCHOR);
                    switched = result.found();
                }
                case PickSilent, InvSwitch -> {
                    FindItemResult result = InvUtils.find(Items.RESPAWN_ANCHOR);
                    switched = result.found();
                }
            }
        }

        if (!switched) {
            return false;
        }

        if (SettingUtils.shouldRotate(RotationType.BlockPlace) && !Managers.ROTATION.start(placeData.pos(), priority, RotationType.BlockPlace, Objects.hash(name + "placing"))) {
            return false;
        }


        if (hand == null) {
            switch (switchMode.get()) {
                case Silent, Normal -> {
                    FindItemResult result = InvUtils.findInHotbar(Items.RESPAWN_ANCHOR);
                    InvUtils.swap(result.slot(), true);
                }
                case PickSilent -> {
                    FindItemResult result = InvUtils.find(Items.RESPAWN_ANCHOR);
                    switched = BOInvUtils.pickSwitch(result.slot());
                }
                case InvSwitch -> {
                    FindItemResult result = InvUtils.find(Items.RESPAWN_ANCHOR);
                    switched = inventorySwitch(result.slot());
                }
            }
        }

        if (!switched) {
            return false;
        }

        place(hand == null ? InteractionHand.MAIN_HAND : hand);

        if (SettingUtils.shouldRotate(RotationType.BlockPlace)) {
            Managers.ROTATION.end(Objects.hash(name + "placing"));
        }

        if (hand == null) {
            switch (switchMode.get()) {
                case Silent -> InvUtils.swapBack();
                case PickSilent -> BOInvUtils.pickSwapBack();
                case InvSwitch -> inventorySwapBack();
            }
        }
        return true;
    }

    private boolean chargeUpdate(BlockPos pos) {
        InteractionHand hand = Managers.HOLDING.isHolding(Items.GLOWSTONE) ? InteractionHand.MAIN_HAND : mc.player.getOffhandItem().getItem() == Items.GLOWSTONE ? InteractionHand.OFF_HAND : null;
        Direction dir = interactionDirection(pos);

        if (dir == null) {
            return false;
        }

        boolean switched = hand != null;

        if (!switched) {
            switch (switchMode.get()) {
                case Silent, Normal -> {
                    FindItemResult result = InvUtils.findInHotbar(Items.GLOWSTONE);
                    switched = result.found();
                }
                case PickSilent, InvSwitch -> {
                    FindItemResult result = InvUtils.find(Items.GLOWSTONE);
                    switched = result.found();
                }
            }
        }

        if (!switched) {
            return false;
        }

        if (SettingUtils.shouldRotate(RotationType.Interact) && !Managers.ROTATION.start(pos, priority, RotationType.Interact, Objects.hash(name + "interact"))) {
            return false;
        }

        if (hand == null) {
            switch (switchMode.get()) {
                case Silent, Normal -> {
                    FindItemResult result = InvUtils.findInHotbar(Items.GLOWSTONE);
                    InvUtils.swap(result.slot(), true);
                }
                case PickSilent -> {
                    FindItemResult result = InvUtils.find(Items.GLOWSTONE);
                    switched = BOInvUtils.pickSwitch(result.slot());
                }
                case InvSwitch -> {
                    FindItemResult result = InvUtils.find(Items.GLOWSTONE);
                    switched = inventorySwitch(result.slot());
                }

            }
        }

        if (!switched) {
            return false;
        }

        interact(pos, dir, hand == null ? InteractionHand.MAIN_HAND : hand);

        if (SettingUtils.shouldRotate(RotationType.Interact)) {
            Managers.ROTATION.end(Objects.hash(name + "interact"));
        }

        if (hand == null) {
            switch (switchMode.get()) {
                case Silent -> InvUtils.swapBack();
                case PickSilent -> BOInvUtils.pickSwapBack();
                case InvSwitch -> inventorySwapBack();
            }
        }
        return true;
    }

    private boolean explodeUpdate(BlockPos pos) {
        if (safeDetonation.get()) return explodeSafe(pos);
        InteractionHand hand = !Managers.HOLDING.isHolding(Items.GLOWSTONE) ? InteractionHand.MAIN_HAND : mc.player.getOffhandItem().getItem() != Items.GLOWSTONE ? InteractionHand.OFF_HAND : null;
        Direction dir = interactionDirection(pos);

        if (dir == null) {
            return false;
        }

        boolean switched = hand != null;

        if (!switched) {
            switch (switchMode.get()) {
                case Silent, Normal -> {
                    FindItemResult result = InvUtils.findInHotbar(stack -> stack.getItem() != Items.GLOWSTONE);
                    switched = result.found();
                }
                case PickSilent, InvSwitch -> {
                    FindItemResult result = InvUtils.find(stack -> stack.getItem() != Items.GLOWSTONE);
                    switched = result.found();
                }
            }
        }

        if (!switched) {
            return false;
        }

        if (SettingUtils.shouldRotate(RotationType.Interact) && !Managers.ROTATION.start(pos, priority, RotationType.Interact, Objects.hash(name + "explode"))) {
            return false;
        }

        if (hand == null) {
            switch (switchMode.get()) {
                case Silent, Normal -> {
                    FindItemResult result = InvUtils.findInHotbar(item -> item.getItem() != Items.GLOWSTONE);
                    InvUtils.swap(result.slot(), true);
                }
                case PickSilent -> {
                    FindItemResult result = InvUtils.find(item -> item.getItem() != Items.GLOWSTONE);
                    switched = BOInvUtils.pickSwitch(result.slot());
                }
                case InvSwitch -> {
                    FindItemResult result = InvUtils.find(item -> item.getItem() != Items.GLOWSTONE);
                    switched = inventorySwitch(result.slot());
                }
            }
        }

        if (!switched) {
            return false;
        }

        interact(pos, dir, hand == null ? InteractionHand.MAIN_HAND : hand);

        if (SettingUtils.shouldRotate(RotationType.Interact)) {
            Managers.ROTATION.end(Objects.hash(name + "explode"));
        }

        if (hand == null) {
            switch (switchMode.get()) {
                case Silent -> InvUtils.swapBack();
                case PickSilent -> BOInvUtils.pickSwapBack();
                case InvSwitch -> inventorySwapBack();
            }
        }
        return true;
    }

    private boolean explodeSafe(BlockPos pos) {
        if (mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.RESPAWN_ANCHOR_WORKS, placePos == null ? mc.player.blockPosition() : placePos)) return false;
        Direction dir = interactionDirection(pos);
        if (dir == null) return false;
        if (SettingUtils.shouldRotate(RotationType.Interact)
            && !Managers.ROTATION.start(pos, priority, RotationType.Interact, Objects.hash(name + "explode"))) return false;

        AbstractContainerMenu handler = mc.player.containerMenu;
        int offhandSlot = -1;
        boolean switchedMain = false;
        try {
            if (mc.player.getOffhandItem().is(Items.GLOWSTONE)) {
                if (switchMode.get() == SwitchMode.Disabled) return false;
                for (int i = 0; i < 36; i++) {
                    if (i != Managers.HOLDING.slot && !mc.player.getInventory().getItem(i).is(Items.GLOWSTONE)) {
                        offhandSlot = inventorySlotId(i);
                        if (offhandSlot >= 0) break;
                    }
                }
                if (offhandSlot < 0) return false;
                mc.gameMode.handleContainerInput(handler.containerId, offhandSlot, 40, ContainerInput.SWAP, mc.player);
            }
            if (Managers.HOLDING.isHolding(Items.GLOWSTONE)) {
                FindItemResult result = switch (switchMode.get()) {
                    case Silent, Normal -> InvUtils.findInHotbar(stack -> !stack.is(Items.GLOWSTONE));
                    default -> InvUtils.find(stack -> !stack.is(Items.GLOWSTONE));
                };
                if (!result.found()) return false;
                switchedMain = switch (switchMode.get()) {
                    case Silent, Normal -> InvUtils.swap(result.slot(), true);
                    case PickSilent -> BOInvUtils.pickSwitch(result.slot());
                    case InvSwitch -> inventorySwitch(result.slot());
                    case Disabled -> false;
                };
                if (!switchedMain) return false;
            }
            interact(pos, dir, InteractionHand.MAIN_HAND);
            return true;
        } finally {
            if (switchedMain) {
                switch (switchMode.get()) {
                    case Silent -> InvUtils.swapBack();
                    case PickSilent -> BOInvUtils.pickSwapBack();
                    case InvSwitch -> inventorySwapBack();
                }
            }
            if (offhandSlot >= 0 && mc.player.containerMenu == handler) {
                mc.gameMode.handleContainerInput(handler.containerId, offhandSlot, 40, ContainerInput.SWAP, mc.player);
            }
            if (SettingUtils.shouldRotate(RotationType.Interact)) Managers.ROTATION.end(Objects.hash(name + "explode"));
        }
    }

    private void interact(BlockPos pos, Direction dir, InteractionHand hand) {
        Vec3 hit = Vec3.atCenterOf(pos);
        if (accurateFacing.get()) hit = hit.add(dir.getStepX() * 0.5, dir.getStepY() * 0.5, dir.getStepZ() * 0.5);
        interactBlock(hand, hit, dir, pos);

        if (interactSwing.get()) clientSwing(interactHand.get(), hand);
    }

    private boolean dmgCheck(double dmg, double self) {
        if (dmg < bestDmg) return false;
        if (dmg < minDmg.get()) return false;
        if (self > maxDmg.get()) return false;
        return dmg / self >= minRatio.get();
    }

    private double getDmg(BlockPos pos) {
        double highest = -1;
        for (Player target : targets) {
            if ((!optimizedCalculation.get() && !revalidateActions.get()) || (target.isAlive() && !target.isRemoved())) {
                highest = Math.max(highest, damage(target, pos, true));
            }
        }
        return highest;
    }

    public enum LogicMode {
        PlaceBreak,
        BreakPlace
    }

    public enum SwitchMode {
        Silent,
        Normal,
        PickSilent,
        InvSwitch,
        Disabled
    }

    public enum AnchorState {
        Air,
        Anchor,
        Loaded
    }

    private record Anchor(AnchorState state, int charges, long time) {
    }
}
