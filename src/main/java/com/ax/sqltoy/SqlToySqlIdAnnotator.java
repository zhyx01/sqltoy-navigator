package com.ax.sqltoy;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.markup.EffectType;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import org.jetbrains.annotations.NotNull;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.util.List;

import javax.swing.JLabel;

/**
 * 为 Java sqlId 字符串添加可视下划线，并对解析不到 XML 定义的候选值置灰。
 * <p>
 * 高置信位置（SqlToy DAO 方法首参）的未定义 sqlId 由 {@link SqlToyUnresolvedSqlIdInspection}
 * 叠加红色波浪线与右侧错误条纹；由于默认主题 {@code ERRORS_ATTRIBUTES} 不覆盖前景色，
 * 这里保留置灰标注以同时呈现「灰字 + 红波浪」。
 *
 * @author ax
 * @date 2026-05-30
 */
public final class SqlToySqlIdAnnotator implements Annotator {

    private static final Color UNDERLINE_COLOR = new Color(104, 168, 113);
    private static final Color UNRESOLVED_SQL_ID_COLOR = new Color(128, 128, 128);
    private static final int TOOLTIP_MIN_WIDTH = 140;
    private static final int TOOLTIP_MAX_WIDTH = 960;
    private static final int TOOLTIP_PADDING = 4;
    private static final String TOOLTIP_MAX_HEIGHT = "60vh";

    private final SqlToySqlHtmlHighlighter htmlHighlighter = new SqlToySqlHtmlHighlighter();

    /**
     * 标注存在匹配 XML 目标的 Java sqlId 字面量。
     *
     * @param element 当前正在标注的 PSI 元素
     * @param holder  用于添加高亮的标注容器
     */
    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        PsiLiteralExpression literalExpression = SqlToyJavaSqlIdResolver.getSqlIdLiteral(element);
        if (literalExpression == null) {
            return;
        }

        String sqlId = SqlToyJavaSqlIdResolver.getSqlId(literalExpression);
        // 不给未解析的候选值加下划线；它们可能只是普通字符串。
        if (sqlId == null) {
            return;
        }

        List<SqlToySqlIdXmlResolver.SqlIdTarget> targets = SqlToySqlIdXmlResolver.findDialectTargets(element.getProject(), sqlId);
        if (targets.isEmpty()) {
            // 默认主题 ERRORS_ATTRIBUTES 不设前景色，保留置灰可与 inspection 的红色波浪线正交叠加。
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                    .range(SqlToyJavaSqlIdResolver.getStringContentTextRange(literalExpression))
                    .enforcedTextAttributes(createForegroundAttributes(UNRESOLVED_SQL_ID_COLOR))
                    .create();
            return;
        }

        var target = targets.get(0);
        SqlToyCopySqlTooltipLinkHandler.cacheSqlText(element.getProject(), sqlId, target.sqlText());

        boolean canGenerateMapKit = SqlToyGenerateMapKitIntention.canGenerate(literalExpression, target);
        int literalOffset = literalExpression.getTextRange().getStartOffset();

        var builder = holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                .range(SqlToyJavaSqlIdResolver.getStringContentTextRange(literalExpression))
                .enforcedTextAttributes(createUnderlineAttributes());
        builder = builder.tooltip(createSqlTooltip(sqlId, target, canGenerateMapKit, literalOffset));
        builder.create();
    }

    /**
     * 创建只包含下划线效果的 sqlId 文本属性。
     *
     * @return 下划线文本属性
     */
    private TextAttributes createUnderlineAttributes() {
        TextAttributes attributes = new TextAttributes();
        attributes.setEffectColor(UNDERLINE_COLOR);
        attributes.setEffectType(EffectType.LINE_UNDERSCORE);
        return attributes;
    }

    /**
     * 创建仅包含前景色的文本属性。
     *
     * @param color 前景色
     * @return 文本属性
     */
    private TextAttributes createForegroundAttributes(@NotNull Color color) {
        TextAttributes attributes = new TextAttributes();
        attributes.setForegroundColor(color);
        return attributes;
    }

    /**
     * 创建用于悬浮提示的 SQL 预览内容，顶部右侧可附带「生成 MapKit」与复制链接。
     *
     * @param sqlId             目标 sqlId
     * @param target            实际命中的 XML 定义，可能与 Java 引用的方言前缀不同
     * @param canGenerateMapKit 是否显示生成 MapKit 入口
     * @param literalOffset     sqlId 字面量文档偏移（供链接回定位）
     * @return IDEA tooltip HTML
     */
    private String createSqlTooltip(
            @NotNull String sqlId,
            @NotNull SqlToySqlIdXmlResolver.SqlIdTarget target,
            boolean canGenerateMapKit,
            int literalOffset
    ) {
        int tooltipWidth = calculateTooltipWidth(target.sqlText());
        String copyHref = SqlToyCopySqlTooltipLinkHandler.buildCopyHref(sqlId);
        String copyIconUri = SqlToyCopySqlTooltipLinkHandler.getCopyIconDataUri();
        // Swing HTMLEditorKit 会忽略 inline <a> 上的 margin-right，这里改用独立 td + padding-right 拉开按钮间距，
        // 同时不引入 &nbsp; 避免全选复制时混入不可见空格字符。
        String actionCellsHtml;
        if (canGenerateMapKit) {
            String mapKitHref = SqlToyGenerateMapKitTooltipLinkHandler.buildMapKitHref(sqlId, literalOffset);
            String mapKitIconUri = SqlToyGenerateMapKitTooltipLinkHandler.getMapKitIconDataUri();
            // IntelliJ 渲染 Base64 图片使用的 BufferedImageView#getToolTipText 读取的是 <img alt="..."> 而非 <a title="...">。
            actionCellsHtml = "<td align='right' style='padding-right:10px;'>"
                    + "<a href='" + mapKitHref + "'>"
                    + "<img src='" + mapKitIconUri + "' alt='生成 MapKit' width='18' height='18' border='0'/>"
                    + "</a></td>"
                    + "<td align='right' width='18'>"
                    + "<a href='" + copyHref + "'>"
                    + "<img src='" + copyIconUri + "' width='18' height='18' border='0'/>"
                    + "</a></td>";
        } else {
            actionCellsHtml = "<td align='right'>"
                    + "<a href='" + copyHref + "'>"
                    + "<img src='" + copyIconUri + "' width='18' height='18' border='0'/>"
                    + "</a></td>";
        }
        // 不把空格替换为 &nbsp;：Swing HTML 会将其解码为 \u00A0（NBSP），全选复制粘贴到 DataGrip 会出现乱码/非法字符。
        // 顶部操作栏直接放在 body 下，避免外层定宽 div 限制 width='100%' 导致图标在宽弹窗中偏移到中间。
        return "<html><body style='margin:0;'>"
                + "<table width='100%' cellspacing='0' cellpadding='0' style='margin:0 0 4px 0;'>"
                + "<tr>"
                + "<td align='left' style='color:#8C9099;'>SQL 预览</td>"
                + actionCellsHtml
                + "</tr>"
                + "</table>"
                + "<div style='"
                + "width:" + tooltipWidth + "px;"
                + "max-height:" + TOOLTIP_MAX_HEIGHT + ";"
                + "overflow-y:auto;"
                + "overflow-x:auto;"
                + "box-shadow:none;"
                + "'>"
                + "<pre style='margin:0;white-space:pre;box-shadow:none;'>"
                + htmlHighlighter.toHtml(target.sqlText(), target.sqlId())
                + "</pre>"
                + "</div>"
                + "</body></html>";
    }

    /**
     * 按等宽字体估算 SQL 悬浮提示宽度，并在极短 SQL 时保留最小宽度以避免操作栏折行。
     *
     * @param sqlText SQL 纯文本
     * @return 计算后的提示宽度（像素）
     */
    private int calculateTooltipWidth(@NotNull String sqlText) {
        FontMetrics fontMetrics = new JLabel().getFontMetrics(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        int contentWidth = 0;
        String[] lines = sqlText.split("\\R", -1);
        for (String line : lines) {
            contentWidth = Math.max(contentWidth, fontMetrics.stringWidth(line.replace("\t", "    ")));
        }
        return Math.max(TOOLTIP_MIN_WIDTH, Math.min(TOOLTIP_MAX_WIDTH, contentWidth + TOOLTIP_PADDING));
    }
}
