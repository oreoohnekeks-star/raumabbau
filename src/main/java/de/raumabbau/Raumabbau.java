package de.raumabbau;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.Set;

public class Raumabbau implements ClientModInitializer {
    private static final int MAX_BLOECKE = 200_000;
    private static final int MAX_TICKS_OHNE_FORTSCHRITT = 200;

    private BlockPos pos1, pos2, ziel;
    private boolean aktiv;
    private int ticksOhneFortschritt;
    private final Set<BlockPos> uebersprungen = new HashSet<>();
    private KeyMapping taste;

    @Override
    public void onInitializeClient() {
        taste = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Raumabbau Start/Stopp", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, KeyMapping.Category.MISC));

        // Linksklick mit Holzspitzhacke = Punkt 1 (der Block bleibt stehen)
        AttackBlockCallback.EVENT.register((player, level, hand, pos, dir) -> {
            if (!markiert(player, level, hand)) return InteractionResult.PASS;
            if (!pos.equals(pos1)) {
                pos1 = pos.immutable();
                meldung("Punkt 1: " + pos1.toShortString());
            }
            return InteractionResult.FAIL;
        });

        // Rechtsklick mit Holzspitzhacke = Punkt 2
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!markiert(player, level, hand)) return InteractionResult.PASS;
            if (!hit.getBlockPos().equals(pos2)) {
                pos2 = hit.getBlockPos().immutable();
                meldung("Punkt 2: " + pos2.toShortString());
            }
            return InteractionResult.FAIL;
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private boolean markiert(Player player, Level level, InteractionHand hand) {
        return level.isClientSide() && !aktiv && hand == InteractionHand.MAIN_HAND
                && player.getMainHandItem().is(Items.WOODEN_PICKAXE);
    }

    private void tick(Minecraft mc) {
        while (taste.consumeClick()) {
            if (aktiv) stopp(mc, "Gestoppt");
            else start(mc);
        }
        if (!aktiv) return;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) { aktiv = false; loslassen(mc); return; }
        loslassen(mc);
        if (mc.screen != null) return;
        if (player.getHealth() <= 10) { stopp(mc, "Gestoppt: wenig Leben"); return; }
        if (!spitzhackeNehmen(mc, player)) { stopp(mc, "Keine passende Spitzhacke gefunden"); return; }

        if (ziel != null && !abbaubar(mc.level, ziel)) {
            ziel = null;
            ticksOhneFortschritt = 0;
        }
        if (ziel == null) ziel = naechstesZiel(mc.level, player);
        if (ziel == null) {
            stopp(mc, uebersprungen.isEmpty() ? "Fertig!" : "Fertig, " + uebersprungen.size() + " Blöcke übersprungen");
            return;
        }
        if (++ticksOhneFortschritt > MAX_TICKS_OHNE_FORTSCHRITT) {
            ueberspringen(ziel);
            return;
        }

        BlockHitResult sicht = sichtAuf(mc.level, player, ziel);
        if (sicht != null && drin(sicht.getBlockPos()) && abbaubar(mc.level, sicht.getBlockPos())) {
            abbauen(mc, player, sicht);
        } else {
            laufen(mc, player);
        }
    }

    private void start(Minecraft mc) {
        if (mc.player == null) return;
        if (pos1 == null || pos2 == null) { meldung("Erst beide Punkte mit der Holzspitzhacke wählen"); return; }
        long groesse = (long) (Math.abs(pos1.getX() - pos2.getX()) + 1)
                * (Math.abs(pos1.getY() - pos2.getY()) + 1)
                * (Math.abs(pos1.getZ() - pos2.getZ()) + 1);
        if (groesse > MAX_BLOECKE) { meldung("Raum zu groß (" + groesse + " Blöcke)"); return; }
        aktiv = true;
        ziel = null;
        ticksOhneFortschritt = 0;
        uebersprungen.clear();
        meldung("Gestartet: " + groesse + " Blöcke");
    }

    private void stopp(Minecraft mc, String text) {
        aktiv = false;
        loslassen(mc);
        meldung(text);
    }

    private void loslassen(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyShift.setDown(false);
        mc.options.keyAttack.setDown(false);
    }

    private void meldung(String text) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) p.displayClientMessage(Component.literal(text), true);
    }

    private void ueberspringen(BlockPos pos) {
        uebersprungen.add(pos);
        ziel = null;
        ticksOhneFortschritt = 0;
    }

    private boolean gut(ItemStack s) {
        return s.is(ItemTags.PICKAXES) && !s.is(Items.WOODEN_PICKAXE)
                && (!s.isDamageableItem() || s.getMaxDamage() - s.getDamageValue() > 10);
    }

    /** Nimmt die schnellste Spitzhacke (nicht Holz) aus dem Inventar in die Hand. */
    private boolean spitzhackeNehmen(Minecraft mc, LocalPlayer player) {
        var inv = player.getInventory();
        BlockState stein = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        int beste = -1;
        float tempo = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (gut(s) && s.getDestroySpeed(stein) > tempo) {
                beste = i;
                tempo = s.getDestroySpeed(stein);
            }
        }
        if (beste < 0) return false;
        if (beste < 9) {
            inv.setSelectedSlot(beste);
        } else {
            mc.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId,
                    beste, inv.getSelectedSlot(), ClickType.SWAP, player);
        }
        return true;
    }

    private boolean drin(BlockPos p) {
        return p.getX() >= Math.min(pos1.getX(), pos2.getX()) && p.getX() <= Math.max(pos1.getX(), pos2.getX())
                && p.getY() >= Math.min(pos1.getY(), pos2.getY()) && p.getY() <= Math.max(pos1.getY(), pos2.getY())
                && p.getZ() >= Math.min(pos1.getZ(), pos2.getZ()) && p.getZ() <= Math.max(pos1.getZ(), pos2.getZ());
    }

    private boolean abbaubar(Level level, BlockPos p) {
        if (uebersprungen.contains(p)) return false;
        BlockState s = level.getBlockState(p);
        // Truhen usw. und Bedrock bleiben stehen
        if (s.isAir() || s.getBlock() instanceof LiquidBlock || s.hasBlockEntity()
                || s.getDestroySpeed(level, p) < 0) return false;
        for (Direction d : Direction.values()) {
            if (level.getFluidState(p.relative(d)).is(FluidTags.LAVA)) return false;
        }
        return true;
    }

    /** Von oben nach unten in 2 Blöcke hohen Scheiben, darin der nächste Block. */
    private BlockPos naechstesZiel(Level level, LocalPlayer player) {
        int minY = Math.min(pos1.getY(), pos2.getY());
        int maxY = Math.max(pos1.getY(), pos2.getY());
        for (int oben = maxY; oben >= minY; oben -= 2) {
            BlockPos beste = null;
            double abstand = Double.MAX_VALUE;
            for (BlockPos p : BlockPos.betweenClosed(
                    Math.min(pos1.getX(), pos2.getX()), Math.max(minY, oben - 1), Math.min(pos1.getZ(), pos2.getZ()),
                    Math.max(pos1.getX(), pos2.getX()), oben, Math.max(pos1.getZ(), pos2.getZ()))) {
                if (!abbaubar(level, p)) continue;
                double d = p.distToCenterSqr(player.getEyePosition());
                if (d < abstand) {
                    abstand = d;
                    beste = p.immutable();
                }
            }
            if (beste != null) return beste;
        }
        return null;
    }

    private BlockHitResult sichtAuf(Level level, LocalPlayer player, BlockPos p) {
        Vec3 auge = player.getEyePosition();
        Vec3 mitte = Vec3.atCenterOf(p);
        BlockHitResult hit = level.clip(new ClipContext(auge, mitte,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        return hit.getLocation().distanceTo(auge) <= player.blockInteractionRange() - 0.2 ? hit : null;
    }

    private void anschauen(LocalPlayer player, Vec3 punkt) {
        Vec3 d = punkt.subtract(player.getEyePosition());
        player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
        player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
    }

    private void abbauen(Minecraft mc, LocalPlayer player, BlockHitResult hit) {
        BlockPos p = hit.getBlockPos();
        // nicht in eine tiefe Höhle graben
        BlockPos fuss = player.blockPosition();
        if (p.equals(fuss.below()) && offen(mc.level, p.below()) && offen(mc.level, p.below(2))
                && offen(mc.level, p.below(3))) {
            ueberspringen(p);
            return;
        }
        anschauen(player, hit.getLocation());
        if (mc.hitResult instanceof BlockHitResult blick && blick.getType() == HitResult.Type.BLOCK
                && blick.getBlockPos().equals(p)) {
            mc.options.keyAttack.setDown(true);
        }
    }

    private boolean offen(Level level, BlockPos p) {
        return level.getBlockState(p).getCollisionShape(level, p).isEmpty();
    }

    private void laufen(Minecraft mc, LocalPlayer player) {
        double dx = ziel.getX() + 0.5 - player.getX();
        double dz = ziel.getZ() + 0.5 - player.getZ();
        if (Math.abs(dx) < 0.3 && Math.abs(dz) < 0.3) return;
        Direction richtung = Math.abs(dx) > Math.abs(dz)
                ? (dx > 0 ? Direction.EAST : Direction.WEST)
                : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        player.setYRot(richtung.toYRot());
        player.setXRot(30);

        Level level = mc.level;
        BlockPos hier = player.blockPosition();
        BlockPos vorne = BlockPos.containing(
                player.getX() + richtung.getStepX() * 0.6, player.getY(), player.getZ() + richtung.getStepZ() * 0.6);

        if (!vorne.equals(hier)) {
            // Weg frei räumen (nur innerhalb des Raums)
            for (BlockPos p : new BlockPos[]{vorne.above(), vorne}) {
                if (offen(level, p)) continue;
                if (drin(p) && abbaubar(level, p)) {
                    BlockHitResult hit = sichtAuf(level, player, p);
                    if (hit != null && hit.getBlockPos().equals(p)) {
                        abbauen(mc, player, hit);
                        return;
                    }
                }
                mc.options.keyJump.setDown(true);
            }
            // Lücke: Brücke bauen
            if (offen(level, vorne) && offen(level, vorne.below()) && offen(level, vorne.below(2))) {
                bruecke(mc, player, hier.below(), richtung);
                return;
            }
            if (level.getFluidState(vorne.below()).is(FluidTags.LAVA)) {
                bruecke(mc, player, hier.below(), richtung);
                return;
            }
        }
        mc.options.keyUp.setDown(true);
    }

    private void bruecke(Minecraft mc, LocalPlayer player, BlockPos stuetze, Direction richtung) {
        mc.options.keyShift.setDown(true);
        var inv = player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(Items.COBBLESTONE) || s.is(Items.COBBLED_DEEPSLATE) || s.is(Items.DIRT)
                    || s.is(Items.NETHERRACK) || s.is(Items.STONE)) {
                inv.setSelectedSlot(i);
                Vec3 punkt = Vec3.atCenterOf(stuetze).add(richtung.getStepX() * 0.5, 0, richtung.getStepZ() * 0.5);
                anschauen(player, punkt);
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(punkt, richtung, stuetze, false));
                return;
            }
        }
        stopp(mc, "Kein Brückenmaterial in der Schnellleiste (z.B. Bruchstein)");
    }
}
