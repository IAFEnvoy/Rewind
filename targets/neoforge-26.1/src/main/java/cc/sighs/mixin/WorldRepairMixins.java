package cc.sighs.mixin;

import javax.annotation.Nullable;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.LayoutElement;

import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Mixin;
import net.minecraft.client.gui.layouts.LinearLayout;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import cc.sighs.rewind.client.WorldRepair;

/** Keep the first row inside vanilla's footer so resize and GUI scaling relayout all three buttons. */
public final class WorldRepairMixins {
    @Mixin(SelectWorldScreen.class)
    public abstract static class SelectWorldRepair {
        @Unique private LinearLayout rewind$row;
        @Unique private Button rewind$repairButton;

        @Redirect(method = "createFooterButtons", require = 2, allow = 2,
                at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/layouts/GridLayout$RowHelper;addChild(Lnet/minecraft/client/gui/layouts/LayoutElement;I)Lnet/minecraft/client/gui/layouts/LayoutElement;"))
        private LayoutElement rewind$footer(GridLayout.RowHelper rows, LayoutElement child, int columns) {
            Button button = (Button) child;
            button.setWidth(100);
            if (this.rewind$row == null) {
                this.rewind$row = rows.addChild(LinearLayout.horizontal().spacing(4), columns * 2);
                this.rewind$row.addChild(button);
                this.rewind$repairButton = this.rewind$row.addChild(Button.builder(
                        Component.translatable("rewind.repair.button"), WorldRepair.PRESS).width(100).build());
                this.rewind$repairButton.active = false;
            } else {
                this.rewind$row.addChild(button);
                this.rewind$row = null;
            }
            return child;
        }

        @Inject(method = "updateButtonStatus", at = @At("TAIL"))
        private void rewind$refreshRepairButton(@Nullable LevelSummary summary, CallbackInfo ci) {
            WorldRepair.rememberSelection(summary);
            if (this.rewind$repairButton != null) {
                this.rewind$repairButton.active = WorldRepair.canRepair(summary);
            }
        }
    }
}
