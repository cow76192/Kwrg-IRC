package me.cookie.kwrg.gui;

import me.cookie.kwrg.ratprotect.ProtectedCredential;
import me.cookie.kwrg.ratprotect.RatProtect;
import me.cookie.kwrg.util.AccountUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class TokenLoginScreen extends Screen {
    private static final StackWalker CALLER_WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final Screen lastScreen;

    private EditBox currentInfoBox;
    private Button copyTokenButton;
    private EditBox tokenField;
    private Button saveButton;
    private Button backButton;

    private Button confirmCopyButton;
    private Button cancelCopyButton;

    private Component statusMessage = Component.empty();
    private boolean isVerifying = false;
    private CompletableFuture<AccountUtil.LoginResult> activeLoginFuture = null;

    private User copyOwner = null;
    private long copySelectedAt = 0L;
    private boolean approving = false;

    public TokenLoginScreen(Screen lastScreen) {
        super(Component.literal("Token 账号切换"));
        this.lastScreen = lastScreen;
    }

    @Override
    protected void init() {
        this.dismissCopyConfirmation();

        int centerX = this.width / 2;
        int centerY = this.height / 2;

        this.currentInfoBox = new EditBox(
                this.font,
                centerX - 150,
                centerY - 40,
                195,
                20,
                Component.literal("当前登录信息")
        );
        this.currentInfoBox.setMaxLength(4096);
        this.currentInfoBox.setEditable(false);
        this.refreshCurrentInfoWidget();
        this.addRenderableWidget(this.currentInfoBox);

        // Handled explicitly in mouseClicked so keyboard Enter/Space or programmatic press cannot trigger copy.
        this.copyTokenButton = Button.builder(Component.literal("复制当前令牌"), button -> {})
                .bounds(centerX + 50, centerY - 40, 100, 20)
                .build();
        this.copyTokenButton.active = !this.isVerifying;
        this.addRenderableWidget(this.copyTokenButton);

        this.tokenField = new EditBox(
                this.font,
                centerX - 150,
                centerY - 5,
                300,
                20,
                Component.literal("Access Token")
        ) {
            @Override
            protected MutableComponent createNarrationMessage() {
                return Component.literal("Access Token");
            }

            @Override
            public boolean keyPressed(KeyEvent event) {
                if (event.isCopy() || event.isCut()) return true;
                return super.keyPressed(event);
            }
        };
        this.tokenField.addFormatter((text, offset) ->
                FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        this.tokenField.setMaxLength(4096);
        this.tokenField.setEditable(!this.isVerifying);
        this.tokenField.setHint(Component.literal("在此粘贴要切换的新 Access Token..."));
        this.addRenderableWidget(this.tokenField);

        this.saveButton = Button.builder(Component.literal("保存"), button -> this.onSave())
                .bounds(centerX - 150, centerY + 25, 145, 20)
                .build();
        this.saveButton.active = !this.isVerifying;
        this.addRenderableWidget(this.saveButton);

        this.backButton = Button.builder(Component.literal("返回"), button -> this.onClose())
                .bounds(centerX + 5, centerY + 25, 145, 20)
                .build();
        this.addRenderableWidget(this.backButton);

        this.confirmCopyButton = Button.builder(Component.literal("请先核对…"), button -> {})
                .bounds(centerX - 101, centerY + 34, 96, 20)
                .build();
        this.confirmCopyButton.visible = false;
        this.confirmCopyButton.active = false;
        this.addRenderableWidget(this.confirmCopyButton);

        this.cancelCopyButton = Button.builder(Component.literal("返回"), button -> {})
                .bounds(centerX + 5, centerY + 34, 96, 20)
                .build();
        this.cancelCopyButton.visible = false;
        this.addRenderableWidget(this.cancelCopyButton);

        this.setInitialFocus(this.tokenField);
    }

    private void refreshCurrentInfoWidget() {
        if (this.currentInfoBox == null || this.minecraft == null) return;

        User user = this.minecraft.getUser();
        this.currentInfoBox.setValue(user.getName());
        this.currentInfoBox.moveCursorToStart(false);
    }

    private boolean copyModal() {
        return this.copyOwner != null;
    }

    private boolean copyReady() {
        if (this.copyOwner == null) return false;
        long elapsed = System.nanoTime() - this.copySelectedAt;
        return elapsed >= TimeUnit.MILLISECONDS.toNanos(700) && elapsed < TimeUnit.SECONDS.toNanos(20);
    }

    private void beginCopyConfirmation() {
        if (this.minecraft == null) return;
        this.copyOwner = this.minecraft.getUser();
        this.copySelectedAt = System.nanoTime();
        this.approving = false;
        this.syncCopyModalVisibility();
    }

    private void dismissCopyConfirmation() {
        this.copyOwner = null;
        this.copySelectedAt = 0L;
        this.approving = false;
        this.syncCopyModalVisibility();
    }

    private void syncCopyModalVisibility() {
        boolean modal = this.copyModal();
        if (this.currentInfoBox != null) this.currentInfoBox.visible = !modal;
        if (this.copyTokenButton != null) {
            this.copyTokenButton.visible = !modal;
            this.copyTokenButton.active = !modal && !this.isVerifying;
        }
        if (this.tokenField != null) this.tokenField.visible = !modal;
        if (this.saveButton != null) {
            this.saveButton.visible = !modal;
            this.saveButton.active = !modal && !this.isVerifying;
        }
        if (this.backButton != null) this.backButton.visible = !modal;
        if (this.confirmCopyButton != null) {
            this.confirmCopyButton.visible = modal;
            this.confirmCopyButton.active = modal && this.copyReady();
        }
        if (this.cancelCopyButton != null) this.cancelCopyButton.visible = modal;
    }

    private boolean localClick(Button target) {
        if (target == null || !target.visible) return false;
        return RatProtect.verifyLocalButtonClick(
                this,
                TokenLoginScreen.class,
                target.getX(),
                target.getY(),
                target.getWidth(),
                target.getHeight()
        );
    }

    private void performCopy() {
        User owner = this.copyOwner;
        try {
            if (owner == null) return;
            this.approving = true;
            boolean copied = ((ProtectedCredential.ClipboardAction) (Object) owner).kwrg$copyConfirmed(this);
            this.statusMessage = copied
                    ? Component.literal("§a✔ 已复制当前令牌 · 30 秒后尝试清除")
                    : Component.literal("§c✘ 未复制，当前账号可能处于离线模式或无有效令牌");
        } finally {
            this.dismissCopyConfirmation();
        }
    }

    public boolean consumeCopyApproval(User user) {
        if (!this.approving) return false;
        this.approving = false;
        if (CALLER_WALKER.getCallerClass() != ProtectedCredential.class) return false;
        Minecraft mc = Minecraft.getInstance();
        return this.copyReady()
                && this.localClick(this.confirmCopyButton)
                && user != null
                && user == this.copyOwner
                && user == mc.getUser();
    }

    private void onSave() {
        if (this.isVerifying || this.copyModal()) return;

        String token = this.tokenField.getValue().trim();
        this.tokenField.setValue("");
        if (token.isEmpty()) {
            this.statusMessage = Component.literal("§c请输入有效的 Token！");
            return;
        }

        this.isVerifying = true;
        this.saveButton.active = false;
        if (this.copyTokenButton != null) this.copyTokenButton.active = false;
        this.tokenField.setEditable(false);
        this.statusMessage = Component.literal("§e正在校验账号信息，请稍候...");

        CompletableFuture<AccountUtil.LoginResult> future = AccountUtil.loginWithToken(token);
        this.activeLoginFuture = future;

        future.thenAccept(result -> {
            this.minecraft.execute(() -> {
                if (this.minecraft.gui.screen() != this || this.activeLoginFuture != future) {
                    return;
                }

                this.isVerifying = false;
                this.saveButton.active = !this.copyModal();
                if (this.copyTokenButton != null) this.copyTokenButton.active = !this.copyModal();
                this.tokenField.setEditable(true);
                this.activeLoginFuture = null;

                if (result.success()) {
                    this.refreshCurrentInfoWidget();
                    this.statusMessage = Component.literal("§a✔ " + result.message());
                } else {
                    this.statusMessage = Component.literal("§c✘ " + result.message());
                }
            });
        });
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (this.copyModal()) {
            if (click.button() == 1) {
                this.dismissCopyConfirmation();
                return true;
            }
            if (click.button() != 0 || doubled) return true;
            double x = click.x(), y = click.y();
            if (this.cancelCopyButton != null && this.cancelCopyButton.isMouseOver(x, y)) {
                this.dismissCopyConfirmation();
                return true;
            }
            if (this.confirmCopyButton != null && this.confirmCopyButton.isMouseOver(x, y) && this.copyReady()) {
                if (this.localClick(this.confirmCopyButton)) {
                    this.performCopy();
                } else {
                    this.dismissCopyConfirmation();
                    this.statusMessage = Component.literal("§c未能验证鼠标操作");
                }
                return true;
            }
            return true;
        }

        if (click.button() == 0 && !doubled && !this.isVerifying
                && this.copyTokenButton != null && this.copyTokenButton.visible
                && this.copyTokenButton.isMouseOver(click.x(), click.y())) {
            if (this.localClick(this.copyTokenButton)) {
                this.beginCopyConfirmation();
            } else {
                this.statusMessage = Component.literal("§c未能验证鼠标操作");
            }
            return true;
        }

        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (this.copyModal()) {
            if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
                this.dismissCopyConfirmation();
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (this.copyModal()) {
            if (System.nanoTime() - this.copySelectedAt >= TimeUnit.SECONDS.toNanos(20)) {
                this.dismissCopyConfirmation();
            } else if (this.confirmCopyButton != null) {
                boolean ready = this.copyReady();
                this.confirmCopyButton.active = ready;
                this.confirmCopyButton.setMessage(Component.literal(ready ? "确认复制" : "请先核对…"));
            }
        }

        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        int centerX = this.width / 2;
        int centerY = this.height / 2;

        if (this.copyModal()) {
            graphics.centeredText(this.font, Component.literal("§c复制当前登录令牌？"), centerX, centerY - 68, 0xFFFF6666);
            graphics.centeredText(this.font, Component.literal("其他应用可以读取剪贴板，获得令牌的人能使用你的账号。"), centerX, centerY - 40, 0xFFFFFFFF);
            graphics.centeredText(this.font, Component.literal("请勿发送给他人。30 秒后尝试清除，剪贴板历史可能保留。"), centerX, centerY - 22, 0xFFFFFFFF);
            graphics.centeredText(this.font, Component.literal("§7仅限本人使用，复制不会关闭保护。"), centerX, centerY - 2, 0xFFAAAAAA);
            return;
        }

        graphics.centeredText(this.font, this.title, centerX, centerY - 70, 0xFFFFFFFF);
        graphics.text(this.font, Component.literal("§7当前登录账户信息:"), centerX - 150, centerY - 52, 0xFFAAAAAA);
        graphics.text(this.font, Component.literal("§7输入新 Token 切换账户:"), centerX - 150, centerY - 17, 0xFFAAAAAA);

        if (!this.statusMessage.getString().isEmpty()) {
            graphics.centeredText(this.font, this.statusMessage, centerX, centerY + 55, 0xFFFFFFFF);
        }
    }

    private void invalidatePendingLogin() {
        this.dismissCopyConfirmation();
        if (this.tokenField != null) this.tokenField.setValue("");
        AccountUtil.cancelPendingLogins();
        if (this.activeLoginFuture != null) {
            this.activeLoginFuture.cancel(true);
            this.activeLoginFuture = null;
        }
        this.isVerifying = false;
    }

    @Override
    public void removed() {
        this.invalidatePendingLogin();
        super.removed();
    }

    @Override
    public void onClose() {
        this.invalidatePendingLogin();
        this.minecraft.gui.setScreen(this.lastScreen);
    }
}