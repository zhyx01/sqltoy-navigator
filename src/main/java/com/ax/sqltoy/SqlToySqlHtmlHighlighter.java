package com.ax.sqltoy;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.ui.JBColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.Color;
import java.awt.Font;
import java.util.Objects;

/**
 * 将 SqlToy SQL 文本渲染为带语法着色的 HTML，供 Java sqlId 悬浮预览使用。
 *
 * @author ax
 * @date 2026-12-05
 */
final class SqlToySqlHtmlHighlighter {

    /**
     * 用于把 SQL 文本词法切分并映射到高亮属性的共享高亮器。
     */
    private static final SqlToySqlSyntaxHighlighter HIGHLIGHTER = new SqlToySqlSyntaxHighlighter();

    /**
     * 适配明暗主题的兜底色（深色与 XML 侧 annotator 对齐，浅色保证白底可读性），
     * 避免主题未配置对应属性时失去区分度。
     */
    private static final Color FALLBACK_FUNCTION = new JBColor(new Color(0x00, 0x62, 0x7A), new Color(86, 156, 214));
    private static final Color FALLBACK_PARAMETER = new JBColor(new Color(0x87, 0x10, 0x94), new Color(220, 220, 120));
    private static final Color FALLBACK_DIRECTIVE = new JBColor(new Color(0x9E, 0x88, 0x0D), new Color(197, 134, 192));
    private static final Color FALLBACK_KEYWORD = new JBColor(new Color(0x00, 0x33, 0xB3), new Color(86, 156, 214));
    private static final Color FALLBACK_STRING = new JBColor(new Color(0x06, 0x7D, 0x17), new Color(206, 145, 120));
    private static final Color FALLBACK_NUMBER = new JBColor(new Color(0x17, 0x50, 0xEB), new Color(181, 206, 168));
    private static final Color FALLBACK_COMMENT = new JBColor(new Color(0x8C, 0x8C, 0x8C), new Color(106, 153, 85));
    private static final Color FALLBACK_TABLE = new JBColor(new Color(0x00, 0x62, 0x7A), new Color(78, 201, 176));
    private static final Color FALLBACK_ALIAS = new JBColor(new Color(0x08, 0x08, 0x08), new Color(156, 220, 254));
    private static final Color FALLBACK_IDENTIFIER = new JBColor(new Color(0x08, 0x08, 0x08), new Color(156, 220, 254));
    private static final Color FALLBACK_OPERATOR = new JBColor(new Color(0x08, 0x08, 0x08), new Color(212, 212, 212));
    private static final Color FALLBACK_PUNCTUATION = new JBColor(new Color(0x08, 0x08, 0x08), new Color(212, 212, 212));
    private static final Color FALLBACK_BAD = new JBColor(new Color(0xCC, 0x00, 0x00), new Color(244, 71, 71));

    /**
     * 把 SQL 纯文本转换为带 {@code <span style="...">} 的 HTML 片段（使用默认词法规则）。
     * <p>
     * 调用方仍需放在 {@code <pre>} 中以保留空白与换行；本方法不替换空格为 {@code &nbsp;}，
     * 避免全选复制时产生 NBSP 乱码。
     *
     * @param sqlText SQL 纯文本
     * @return 已转义并着色的 HTML 片段
     */
    @NotNull String toHtml(@NotNull String sqlText) {
        return toHtml(sqlText, null);
    }

    /**
     * 按目标 XML 定义 ID 对应的方言词法规则，将 SQL 纯文本转换为带样式的 HTML 片段。
     *
     * @param sqlText      SQL 纯文本
     * @param definitionId 实际命中的 XML SQL 定义 ID，可为空
     * @return 已转义并着色的 HTML 片段
     */
    @NotNull String toHtml(@NotNull String sqlText, @Nullable String definitionId) {
        if (sqlText.isEmpty()) {
            return "";
        }

        EditorColorsScheme scheme = EditorColorsManager.getInstance().getGlobalScheme();
        StringBuilder html = new StringBuilder(sqlText.length() * 2);
        Lexer lexer = new SqlToySqlLexer(definitionId);
        lexer.start(sqlText, 0, sqlText.length(), 0);

        while (Objects.nonNull(lexer.getTokenType())) {
            IElementType tokenType = lexer.getTokenType();
            String tokenText = sqlText.substring(lexer.getTokenStart(), lexer.getTokenEnd());
            String escaped = StringUtil.escapeXmlEntities(tokenText);

            if (tokenType == TokenType.WHITE_SPACE) {
                html.append(escaped);
                lexer.advance();
                continue;
            }

            Color color = resolveForeground(scheme, tokenType);
            int fontType = resolveFontType(scheme, tokenType);
            if (Objects.isNull(color) && fontType == Font.PLAIN) {
                html.append(escaped);
            } else {
                html.append("<span style='");
                if (Objects.nonNull(color)) {
                    html.append("color:").append(toCssHex(color)).append(';');
                }
                if ((fontType & Font.BOLD) != 0) {
                    html.append("font-weight:bold;");
                }
                if ((fontType & Font.ITALIC) != 0) {
                    html.append("font-style:italic;");
                }
                html.append("'>").append(escaped).append("</span>");
            }

            lexer.advance();
        }

        return html.toString();
    }

    /**
     * 解析词法单元前景色：优先当前编辑器配色，缺失时回退到与 XML 高亮相近的固定色。
     *
     * @param scheme    当前全局配色
     * @param tokenType 词法单元类型
     * @return 前景色；括号等不着色类型返回 null
     */
    private static @Nullable Color resolveForeground(
            @NotNull EditorColorsScheme scheme,
            @NotNull IElementType tokenType
    ) {
        TextAttributes attributes = resolveAttributes(scheme, tokenType);
        if (Objects.nonNull(attributes) && Objects.nonNull(attributes.getForegroundColor())) {
            return attributes.getForegroundColor();
        }
        return fallbackForeground(tokenType);
    }

    /**
     * 解析词法单元字体样式。
     *
     * @param scheme    当前全局配色
     * @param tokenType 词法单元类型
     * @return {@link Font} 位掩码
     */
    private static int resolveFontType(
            @NotNull EditorColorsScheme scheme,
            @NotNull IElementType tokenType
    ) {
        TextAttributes attributes = resolveAttributes(scheme, tokenType);
        return Objects.nonNull(attributes) ? attributes.getFontType() : Font.PLAIN;
    }

    /**
     * 从高亮器映射拿到主题属性。
     *
     * @param scheme    当前全局配色
     * @param tokenType 词法单元类型
     * @return 文本属性；无映射时返回 null
     */
    private static @Nullable TextAttributes resolveAttributes(
            @NotNull EditorColorsScheme scheme,
            @NotNull IElementType tokenType
    ) {
        TextAttributesKey[] keys = HIGHLIGHTER.getTokenHighlights(tokenType);
        if (keys.length == 0) {
            return null;
        }
        return scheme.getAttributes(keys[0]);
    }

    /**
     * 主题未提供前景色时的兜底颜色。
     *
     * @param tokenType 词法单元类型
     * @return 兜底色；不需要着色时返回 null
     */
    private static @Nullable Color fallbackForeground(@NotNull IElementType tokenType) {
        if (tokenType == SqlToySqlTokenTypes.KEYWORD) {
            return FALLBACK_KEYWORD;
        }
        if (tokenType == SqlToySqlTokenTypes.FUNCTION) {
            return FALLBACK_FUNCTION;
        }
        if (tokenType == SqlToySqlTokenTypes.PARAMETER) {
            return FALLBACK_PARAMETER;
        }
        if (tokenType == SqlToySqlTokenTypes.DIRECTIVE) {
            return FALLBACK_DIRECTIVE;
        }
        if (tokenType == SqlToySqlTokenTypes.STRING) {
            return FALLBACK_STRING;
        }
        if (tokenType == SqlToySqlTokenTypes.NUMBER) {
            return FALLBACK_NUMBER;
        }
        if (tokenType == SqlToySqlTokenTypes.LINE_COMMENT || tokenType == SqlToySqlTokenTypes.BLOCK_COMMENT) {
            return FALLBACK_COMMENT;
        }
        if (tokenType == SqlToySqlTokenTypes.TABLE) {
            return FALLBACK_TABLE;
        }
        if (tokenType == SqlToySqlTokenTypes.TABLE_ALIAS || tokenType == SqlToySqlTokenTypes.ALIAS) {
            return FALLBACK_ALIAS;
        }
        if (tokenType == SqlToySqlTokenTypes.IDENTIFIER) {
            return FALLBACK_IDENTIFIER;
        }
        if (tokenType == SqlToySqlTokenTypes.OPERATOR) {
            return FALLBACK_OPERATOR;
        }
        if (tokenType == SqlToySqlTokenTypes.PUNCTUATION) {
            return FALLBACK_PUNCTUATION;
        }
        if (tokenType == TokenType.BAD_CHARACTER) {
            return FALLBACK_BAD;
        }
        return null;
    }

    /**
     * 将颜色格式化为 CSS 十六进制。
     *
     * @param color 颜色
     * @return {@code #rrggbb}
     */
    private static @NotNull String toCssHex(@NotNull Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }
}
