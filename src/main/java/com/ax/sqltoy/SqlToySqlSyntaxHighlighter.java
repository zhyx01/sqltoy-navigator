package com.ax.sqltoy;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.HighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;

/**
 * 将 SqlToy SQL 词法单元类型映射到 IntelliJ 编辑器颜色属性。
 *
 * @author ax
 * @date 2026-05-30
 */
public final class SqlToySqlSyntaxHighlighter extends SyntaxHighlighterBase {

    // 使用主题托管的属性，让大多数颜色跟随当前 IDE 配色方案。
    private static final TextAttributesKey KEYWORD = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_KEYWORD",
            DefaultLanguageHighlighterColors.KEYWORD
    );
    private static final TextAttributesKey IDENTIFIER = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_IDENTIFIER",
            DefaultLanguageHighlighterColors.INSTANCE_FIELD
    );
    private static final TextAttributesKey FUNCTION = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_FUNCTION",
            DefaultLanguageHighlighterColors.FUNCTION_CALL
    );
    private static final TextAttributesKey TABLE = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_TABLE",
            DefaultLanguageHighlighterColors.CLASS_NAME
    );
    private static final TextAttributesKey ALIAS = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_ALIAS",
            DefaultLanguageHighlighterColors.LOCAL_VARIABLE
    );
    private static final TextAttributesKey PARAMETER = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_PARAMETER",
            DefaultLanguageHighlighterColors.CONSTANT
    );
    private static final TextAttributesKey DIRECTIVE = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_DIRECTIVE",
            DefaultLanguageHighlighterColors.METADATA
    );
    private static final TextAttributesKey STRING = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_STRING",
            DefaultLanguageHighlighterColors.STRING
    );
    private static final TextAttributesKey NUMBER = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_NUMBER",
            DefaultLanguageHighlighterColors.NUMBER
    );
    private static final TextAttributesKey COMMENT = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_COMMENT",
            DefaultLanguageHighlighterColors.LINE_COMMENT
    );
    private static final TextAttributesKey OPERATOR = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_OPERATOR",
            DefaultLanguageHighlighterColors.OPERATION_SIGN
    );
    private static final TextAttributesKey PUNCTUATION = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_PUNCTUATION",
            DefaultLanguageHighlighterColors.COMMA
    );
    private static final TextAttributesKey BAD_CHARACTER = TextAttributesKey.createTextAttributesKey(
            "SQLTOY_SQL_BAD_CHARACTER",
            HighlighterColors.BAD_CHARACTER
    );

    // IntelliJ 要求每种词法单元类型返回属性数组。
    private static final TextAttributesKey[] KEYWORD_KEYS = pack(KEYWORD);
    private static final TextAttributesKey[] IDENTIFIER_KEYS = pack(IDENTIFIER);
    private static final TextAttributesKey[] FUNCTION_KEYS = pack(FUNCTION);
    private static final TextAttributesKey[] TABLE_KEYS = pack(TABLE);
    private static final TextAttributesKey[] ALIAS_KEYS = pack(ALIAS);
    private static final TextAttributesKey[] PARAMETER_KEYS = pack(PARAMETER);
    private static final TextAttributesKey[] DIRECTIVE_KEYS = pack(DIRECTIVE);
    private static final TextAttributesKey[] STRING_KEYS = pack(STRING);
    private static final TextAttributesKey[] NUMBER_KEYS = pack(NUMBER);
    private static final TextAttributesKey[] COMMENT_KEYS = pack(COMMENT);
    private static final TextAttributesKey[] OPERATOR_KEYS = pack(OPERATOR);
    private static final TextAttributesKey[] PUNCTUATION_KEYS = pack(PUNCTUATION);
    private static final TextAttributesKey[] BAD_CHARACTER_KEYS = pack(BAD_CHARACTER);
    private static final TextAttributesKey[] EMPTY_KEYS = TextAttributesKey.EMPTY_ARRAY;

    /**
     * 创建用于语法高亮的词法分析器。
     *
     * @return 新的 SqlToy SQL 词法分析器
     */
    @Override
    public @NotNull Lexer getHighlightingLexer() {
        return new SqlToySqlLexer();
    }

    /**
     * 返回词法单元类型对应的编辑器属性。
     *
     * @param tokenType {@link SqlToySqlLexer} 产生的词法单元类型
     * @return attributes for the token, or an empty array when this plugin should not color it
     */
    @Override
    public TextAttributesKey @NotNull [] getTokenHighlights(IElementType tokenType) {
        // Bracket tokens intentionally fall through to EMPTY_KEYS for Rainbow Brackets compatibility.
        if (tokenType == SqlToySqlTokenTypes.KEYWORD) {
            return KEYWORD_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.IDENTIFIER) {
            return IDENTIFIER_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.FUNCTION) {
            return FUNCTION_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.TABLE) {
            return TABLE_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.TABLE_ALIAS) {
            return ALIAS_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.ALIAS) {
            return ALIAS_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.PARAMETER) {
            return PARAMETER_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.DIRECTIVE) {
            return DIRECTIVE_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.STRING) {
            return STRING_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.NUMBER) {
            return NUMBER_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.LINE_COMMENT || tokenType == SqlToySqlTokenTypes.BLOCK_COMMENT) {
            return COMMENT_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.OPERATOR) {
            return OPERATOR_KEYS;
        }
        if (tokenType == SqlToySqlTokenTypes.PUNCTUATION) {
            return PUNCTUATION_KEYS;
        }
        if (tokenType == TokenType.BAD_CHARACTER) {
            return BAD_CHARACTER_KEYS;
        }

        return EMPTY_KEYS;
    }
}
