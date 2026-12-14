package me.cookie.cookieGlib.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** 按顺序管理子组件；普通容器纵向排列，根容器保留子组件的自由位置。 */
public class UiContainer extends UiComponent {

    protected final List<UiComponent> children = new ArrayList<>();
    private final boolean vertical;
    private UiComponent @Nullable [] snapshot;
    private int paddingTop;
    private int paddingRight;
    private int paddingBottom;
    private int paddingLeft;
    private @Nullable ScreenRectangle viewport;

    /** 创建纵向容器。 */
    public UiContainer(int width, int height) {
        this(width, height, true);
    }

    /** 创建纵向或由调用方安排位置的容器。 */
    protected UiContainer(int width, int height, boolean vertical) {
        this.vertical = vertical;
        sizing(width, height);
    }

    /** 设置上、右、下、左内边距。 */
    public final void padding(int top, int right, int bottom, int left) {
        if (paddingTop == top && paddingRight == right && paddingBottom == bottom && paddingLeft == left) {
            return;
        }
        paddingTop = top;
        paddingRight = right;
        paddingBottom = bottom;
        paddingLeft = left;
        invalidateLayout();
    }

    /** 将子组件加入绘制和输入顺序的末尾。 */
    public final void child(UiComponent component) {
        for (UiComponent ancestor = this; ancestor != null; ancestor = ancestor.parent) {
            if (component == ancestor) {
                throw new IllegalArgumentException("界面组件不能成为自己的后代");
            }
        }
        if (component.parent != null) {
            component.parent.removeChild(component);
        }
        component.parent = this;
        children.add(component);
        childrenChanged();
    }

    /** 取出组件，并释放其子树正在持有的输入。 */
    public final void removeChild(UiComponent component) {
        if (children.remove(component)) {
            childrenChanged();
            component.parent = null;
            UiRoot root = root();
            if (root != null) {
                root.detached(component);
            }
        }
    }

    /** 清空当前组件，允许失焦回调再提交新的组件。 */
    public final void clearChildren() {
        if (children.isEmpty()) {
            return;
        }
        UiComponent[] previous = snapshot();
        children.clear();
        childrenChanged();
        UiRoot root = root();
        for (UiComponent child : previous) {
            child.parent = null;
        }
        if (root != null) {
            for (UiComponent child : previous) {
                if (child.parent == null) {
                    root.detached(child);
                }
            }
        }
    }

    /** 在渲染循环内复用当前结构，组件回调可以安全地增删节点。 */
    final UiComponent[] snapshot() {
        if (snapshot == null) {
            snapshot = children.toArray(UiComponent[]::new);
        }
        return snapshot;
    }

    /** 同步更新快照与布局标记。 */
    private void childrenChanged() {
        snapshot = null;
        invalidateLayout();
    }

    /** 沿父节点查找负责输入的根容器。 */
    private @Nullable UiRoot root() {
        for (UiContainer ancestor = this; ancestor != null; ancestor = ancestor.parent) {
            if (ancestor instanceof UiRoot root) {
                return root;
            }
        }
        return null;
    }

    /** 测量组的子节点，并根据内容决定高度。 */
    @Override
    void layout(int availableWidth, int availableHeight) {
        super.layout(availableWidth, availableHeight);
        int innerWidth = width - paddingLeft - paddingRight;
        int innerHeight = (heightRule == CONTENT ? availableHeight : height) - paddingTop - paddingBottom;
        for (UiComponent child : snapshot()) {
            child.measure(innerWidth, innerHeight - child.topMargin - child.bottomMargin);
        }
        if (vertical) {
            placeChildren();
        }
    }

    /** 移动容器时保持后代与容器的相对位置。 */
    @Override
    public final void moveTo(int x, int y) {
        int dx = x - this.x;
        int dy = y - this.y;
        if (dx == 0 && dy == 0) {
            return;
        }
        super.moveTo(x, y);
        for (UiComponent child : snapshot()) {
            child.moveTo(child.x + dx, child.y + dy);
        }
    }

    /** 设置滚动容器中子组件可接受输入的范围。 */
    protected final void childViewport(int x, int y, int width, int height) {
        int visibleWidth = Math.max(0, width);
        int visibleHeight = Math.max(0, height);
        if (viewport == null || viewport.left() != x || viewport.top() != y
                || viewport.width() != visibleWidth || viewport.height() != visibleHeight) {
            viewport = new ScreenRectangle(x, y, visibleWidth, visibleHeight);
        }
    }

    /** 测试指针是否可以透过滚动视口命中子组件。 */
    final boolean childViewportContains(double x, double y) {
        return viewport == null || (x >= viewport.left() && x < viewport.right()
                && y >= viewport.top() && y < viewport.bottom());
    }

    /** 返回子组件的键盘导航可见性。 */
    final boolean childVisible(UiComponent child) {
        return viewport == null || viewport.overlaps(child.getRectangle());
    }

    /** 使用实际的子组件高度重排自适应容器。 */
    private void placeChildren() {
        int top = y + paddingTop;
        for (UiComponent child : snapshot()) {
            top += child.topMargin;
            child.moveTo(x + paddingLeft, top);
            top += child.height + child.bottomMargin;
        }
        if (heightRule == CONTENT) {
            height = top - y + paddingBottom;
        }
    }

    /** 按挂载顺序绘制子节点，跳过已卸载或位于视口外的节点。 */
    @Override
    public void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, float delta) {
        if (vertical && heightRule == CONTENT) {
            placeChildren();
        }
        for (UiComponent child : snapshot()) {
            if (child.parent == this && childVisible(child)) {
                child.draw(graphics, mouseX, mouseY, partialTick, delta);
            }
        }
    }
}
