package com.ax.sqltoy;

import com.intellij.codeInsight.highlighting.TooltipLinkHandler;
import com.intellij.codeInsight.hint.HintManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.ui.JBColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.datatransfer.StringSelection;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 处理 Java sqlId 原生悬浮提示中的复制链接点击，将原始 SQL 纯文本写入系统剪贴板。
 * <p>
 * 点击事件运行在 EDT，优先读取 {@link SqlToySqlIdAnnotator} 在后台解析时写入的
 * Project 级有界纯文本缓存（仅存 {@code sqlId -> sqlText}，不持有 PSI 引用），
 * 避免在 EDT 触发全项目索引查找，并保证复制结果不含 HTML 空格占位符。
 *
 * @author ax
 * @date 2026-11-28
 */
public final class SqlToyCopySqlTooltipLinkHandler extends TooltipLinkHandler {

    /**
     * 与 {@code plugin.xml} 中 {@code codeInsight.linkHandler} 注册保持一致的链接前缀。
     */
    static final String LINK_PREFIX = "#sqltoy-copy/";

    /**
     * 单个项目内保留的最近悬浮 SQL 文本条目上限。
     */
    private static final int MAX_CACHED_SQL_COUNT = 64;

    /**
     * 挂在 {@link Project} 上的有界纯文本缓存键。
     */
    private static final Key<Map<String, String>> TOOLTIP_SQL_CACHE_KEY = Key.create("SqlToyTooltipSqlCache");

    /**
     * 浅色主题下复制图标的 Data URI（延迟渲染并缓存）。
     */
    private static final String LIGHT_COPY_ICON_DATA_URI = createCopyIconDataUri(new Color(0x4E, 0x51, 0x57));

    /**
     * 深色主题下复制图标的 Data URI（延迟渲染并缓存）。
     */
    private static final String DARK_COPY_ICON_DATA_URI = createCopyIconDataUri(new Color(0xCE, 0xD0, 0xD6));

    /**
     * 获取适配当前 IDE 明暗主题的复制图标 Data URI。
     *
     * @return {@code data:image/png;base64,...} 图标地址
     */
    static @NotNull String getCopyIconDataUri() {
        return JBColor.isBright() ? LIGHT_COPY_ICON_DATA_URI : DARK_COPY_ICON_DATA_URI;
    }

    /**
     * 构造复制 SQL 悬浮提示链接的 {@code href} 值。
     *
     * @param sqlId 目标 sqlId
     * @return 带前缀且完成 URL 编码的链接地址
     */
    static @NotNull String buildCopyHref(@NotNull String sqlId) {
        return LINK_PREFIX + URLEncoder.encode(sqlId, StandardCharsets.UTF_8);
    }

    /**
     * 缓存最近渲染到悬浮提示中的原始 SQL 纯文本。
     *
     * @param project 当前项目
     * @param sqlId   目标 sqlId
     * @param sqlText 原始 SQL 纯文本
     */
    static void cacheSqlText(@NotNull Project project, @NotNull String sqlId, @NotNull String sqlText) {
        Map<String, String> cache = getOrCreateCache(project);
        synchronized (cache) {
            cache.put(sqlId, sqlText);
        }
    }

    /**
     * 响应悬浮提示内「复制」链接点击事件，将 SQL 纯文本复制到系统剪贴板。
     *
     * @param refSuffix 去掉前缀后的链接参数（URL 编码的 sqlId）
     * @param editor    当前编辑器
     * @return 处理成功并需要关闭提示框时返回 true
     */
    @Override
    public boolean handleLink(@NotNull String refSuffix, @NotNull Editor editor) {
        String sqlId = decodeSqlId(refSuffix);
        if (Objects.isNull(sqlId) || sqlId.isEmpty()) {
            return false;
        }

        Project project = editor.getProject();
        if (Objects.isNull(project) || project.isDisposed()) {
            return false;
        }

        String sqlText = getCachedSqlText(project, sqlId);
        if (Objects.isNull(sqlText)) {
            sqlText = resolveSqlTextFallback(project, sqlId);
        }
        if (Objects.isNull(sqlText)) {
            return false;
        }

        CopyPasteManager.getInstance().setContents(new StringSelection(sqlText));
        // handleLink 返回 true 后平台会立即关闭原 tooltip，这里延迟到下一个 EDT 轮次弹出轻提示。
        SwingUtilities.invokeLater(() -> {
            if (!editor.isDisposed()) {
                HintManager.getInstance().showInformationHint(editor, "已复制 SQL");
            }
        });
        return true;
    }

    /**
     * 获取或惰性创建挂在项目上的有界 LRU 缓存。
     *
     * @param project 当前项目
     * @return 有界缓存 Map
     */
    private static @NotNull Map<String, String> getOrCreateCache(@NotNull Project project) {
        Map<String, String> existing = project.getUserData(TOOLTIP_SQL_CACHE_KEY);
        if (Objects.nonNull(existing)) {
            return existing;
        }

        synchronized (SqlToyCopySqlTooltipLinkHandler.class) {
            Map<String, String> current = project.getUserData(TOOLTIP_SQL_CACHE_KEY);
            if (Objects.nonNull(current)) {
                return current;
            }

            Map<String, String> created = new LinkedHashMap<>(MAX_CACHED_SQL_COUNT, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_CACHED_SQL_COUNT;
                }
            };
            project.putUserData(TOOLTIP_SQL_CACHE_KEY, created);
            return created;
        }
    }

    /**
     * 从项目有界缓存中读取 SQL 纯文本。
     *
     * @param project 当前项目
     * @param sqlId   目标 sqlId
     * @return 缓存的 SQL 纯文本；未命中时返回 null
     */
    private static @Nullable String getCachedSqlText(@NotNull Project project, @NotNull String sqlId) {
        Map<String, String> cache = project.getUserData(TOOLTIP_SQL_CACHE_KEY);
        if (Objects.isNull(cache)) {
            return null;
        }

        synchronized (cache) {
            return cache.get(sqlId);
        }
    }

    /**
     * 缓存未命中时的回退解析，遵守索引未就绪短路规则。
     *
     * @param project 当前项目
     * @param sqlId   目标 sqlId
     * @return 首个匹配 XML 定义的 SQL 纯文本；无法解析时返回 null
     */
    private static @Nullable String resolveSqlTextFallback(@NotNull Project project, @NotNull String sqlId) {
        if (DumbService.isDumb(project)) {
            return null;
        }

        List<SqlToySqlIdXmlResolver.SqlIdTarget> targets =
                SqlToySqlIdXmlResolver.findDialectTargets(project, sqlId);
        return targets.isEmpty() ? null : targets.get(0).sqlText();
    }

    /**
     * 对链接中的 sqlId 做 UTF-8 URL 解码。
     *
     * @param refSuffix 编码后的 sqlId
     * @return 解码后的 sqlId；编码非法时返回 null
     */
    private static @Nullable String decodeSqlId(@NotNull String refSuffix) {
        try {
            return URLDecoder.decode(refSuffix, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * 绘制 2x 高清（36x36）空心双矩形复制图标并编码为 PNG Data URI。
     *
     * @param strokeColor 图标线条颜色
     * @return PNG Base64 Data URI
     */
    private static @NotNull String createCopyIconDataUri(@NotNull Color strokeColor) {
        BufferedImage image = new BufferedImage(36, 36, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(strokeColor);
            graphics.setStroke(new BasicStroke(2.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            // 右上前景空心圆角矩形
            graphics.draw(new RoundRectangle2D.Float(11.5f, 3.5f, 18.5f, 22.0f, 4.0f, 4.0f));
            // 左下背景 L 形圆角折线
            Path2D.Float backFrame = new Path2D.Float();
            backFrame.moveTo(6.0f, 10.5f);
            backFrame.lineTo(6.0f, 28.5f);
            backFrame.quadTo(6.0f, 31.5f, 9.0f, 31.5f);
            backFrame.lineTo(23.5f, 31.5f);
            graphics.draw(backFrame);
        } finally {
            graphics.dispose();
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", output);
        } catch (IOException ex) {
            return "";
        }
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
    }
}
