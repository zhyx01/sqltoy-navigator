package com.ax.sqltoy.console;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorCustomElementRenderer;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.ui.JBColor;
import com.intellij.util.IconUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/**
 * 在控制台 sqlId 行尾或 SQL 正文前绘制原生小型复制图标的内联元素渲染器。
 * <p>
 * 特点：
 * <ul>
 *     <li>直接持有该次执行报告对应的 sqlId 或完整 SQL，确保复制入口与单次执行报告强绑定；</li>
 *     <li>使用 IntelliJ Platform 原生复制图标 {@link AllIcons.Actions#Copy}，自动适配暗色与亮色主题；</li>
 *     <li>只绘制紧凑图标（无文字），默认低调半透明，悬停时呈现柔和圆角高亮反馈；</li>
 *     <li>不修改控制台原始文档文本，不影响日志颜色、字体与原有超链接。</li>
 * </ul>
 *
 * @author ax
 * @date 2026-12-11
 */
final class SqlToyCopyInlayRenderer implements EditorCustomElementRenderer {

    /**
     * 图标与行尾 sqlId 文本之间的水平间距（像素）。
     */
    private static final int LEFT_GAP_PX = 6;

    /**
     * 悬停背景圆角矩形相对图标四周的内边距（像素）。
     */
    private static final int HOVER_PADDING_PX = 3;

    /**
     * 悬停高亮圆角半径（像素）。
     */
    private static final int HOVER_ARC_PX = 6;

    /**
     * 图标最大绘制尺寸（像素），保持与控制台字体协调的紧凑外观。
     */
    private static final int MAX_ICON_SIZE_PX = 14;

    /**
     * 图标最小绘制尺寸（像素）。
     */
    private static final int MIN_ICON_SIZE_PX = 10;

    /**
     * 非悬停状态下的图标透明度，保持视觉低调不干扰阅读日志。
     */
    private static final float NORMAL_ALPHA = 0.72f;

    /**
     * 兼容亮色和暗色主题的悬停柔和底色。
     */
    private static final Color HOVER_BACKGROUND = new JBColor(
            new Color(0x00, 0x00, 0x00, 22),
            new Color(0xFF, 0xFF, 0xFF, 28)
    );

    private final String sqlId;
    private final @Nullable String sql;
    private boolean hovered;

    /**
     * 按当前行高缓存的缩放后图标，避免每次重绘重复构造 Icon。
     */
    private int cachedTargetSize = -1;
    private Icon cachedIcon;

    /**
     * 为单次 SqlToy 执行报告创建复制图标渲染器。
     *
     * @param sqlId 对应的 sqlId
     * @param sql   该次执行提取出的完整 SQL；为 {@code null} 时表示复制纯 sqlId
     */
    SqlToyCopyInlayRenderer(@NotNull String sqlId, @Nullable String sql) {
        this.sqlId = sqlId;
        this.sql = sql;
    }

    /**
     * 返回点击该图标时写入剪贴板的文本（纯 sqlId 或完整 SQL）。
     *
     * @return 待复制文本
     */
    @NotNull String copyText() {
        return sql == null ? sqlId : sql;
    }

    /**
     * 返回提示文案中使用的内容标签。
     *
     * @return {@code "sqlId"} 或 {@code "完整 SQL"}
     */
    @NotNull String label() {
        return sql == null ? "sqlId" : "完整 SQL";
    }

    /**
     * 返回当前复制入口绑定的 sqlId。
     *
     * @return sqlId
     */
    @NotNull String getSqlId() {
        return sqlId;
    }

    /**
     * 更新悬停状态，状态变化时返回 true 以便调用方触发局部重绘。
     *
     * @param hovered 是否处于鼠标悬停态
     * @return 悬停态是否发生变化
     */
    boolean setHovered(boolean hovered) {
        if (this.hovered == hovered) {
            return false;
        }
        this.hovered = hovered;
        return true;
    }

    @Override
    public int calcWidthInPixels(@NotNull Inlay inlay) {
        Icon icon = resolveIcon(inlay.getEditor());
        return LEFT_GAP_PX + icon.getIconWidth() + HOVER_PADDING_PX * 2;
    }

    @Override
    public void paint(
            @NotNull Inlay inlay,
            @NotNull Graphics g,
            @NotNull Rectangle targetRegion,
            @NotNull TextAttributes textAttributes
    ) {
        Editor editor = inlay.getEditor();
        Icon icon = resolveIcon(editor);
        int iconWidth = icon.getIconWidth();
        int iconHeight = icon.getIconHeight();

        int boxWidth = iconWidth + HOVER_PADDING_PX * 2;
        int boxHeight = Math.min(targetRegion.height, iconHeight + HOVER_PADDING_PX * 2);
        int boxX = targetRegion.x + LEFT_GAP_PX;
        int boxY = targetRegion.y + (targetRegion.height - boxHeight) / 2;

        int iconX = boxX + (boxWidth - iconWidth) / 2;
        int iconY = boxY + (boxHeight - iconHeight) / 2;

        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (hovered) {
                g2.setColor(HOVER_BACKGROUND);
                g2.fillRoundRect(boxX, boxY, boxWidth, boxHeight, HOVER_ARC_PX, HOVER_ARC_PX);
            } else {
                Composite previous = g2.getComposite();
                if (previous instanceof AlphaComposite alpha) {
                    g2.setComposite(AlphaComposite.getInstance(
                            AlphaComposite.SRC_OVER,
                            alpha.getAlpha() * NORMAL_ALPHA
                    ));
                } else {
                    g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, NORMAL_ALPHA));
                }
            }
            icon.paintIcon(editor.getContentComponent(), g2, iconX, iconY);
        } finally {
            g2.dispose();
        }
    }

    private @NotNull Icon resolveIcon(@NotNull Editor editor) {
        int lineHeight = editor.getLineHeight();
        int targetSize = Math.max(MIN_ICON_SIZE_PX, Math.min(MAX_ICON_SIZE_PX, lineHeight - 3));
        if (cachedIcon != null && cachedTargetSize == targetSize) {
            return cachedIcon;
        }

        Icon baseIcon = AllIcons.Actions.Copy;
        int baseHeight = Math.max(1, baseIcon.getIconHeight());
        if (targetSize >= baseHeight) {
            cachedIcon = baseIcon;
        } else {
            float scale = (float) targetSize / (float) baseHeight;
            cachedIcon = IconUtil.scale(baseIcon, editor.getContentComponent(), scale);
        }
        cachedTargetSize = targetSize;
        return cachedIcon;
    }
}
