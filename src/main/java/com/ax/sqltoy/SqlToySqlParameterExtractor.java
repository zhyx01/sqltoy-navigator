package com.ax.sqltoy;

import com.intellij.lexer.Lexer;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 从 SqlToy SQL 文本中抽取命名参数（{@code :paramName}），保序去重。
 * <p>
 * {@code :staffIds[i]} 在词法上拆成 {@code :staffIds} 与下标，因此结果为 {@code staffIds}。
 *
 * @author ax
 * @date 2026-12-05
 */
final class SqlToySqlParameterExtractor {

    private SqlToySqlParameterExtractor() {
    }

    /**
     * 抽取 SQL 中出现的命名参数名（不含冒号）。
     *
     * @param sqlText SQL 纯文本
     * @return 保序去重后的参数名列表
     */
    static @NotNull List<String> extractParameterNames(@NotNull String sqlText) {
        if (sqlText.isEmpty()) {
            return List.of();
        }

        Set<String> unique = new LinkedHashSet<>();
        Lexer lexer = new SqlToySqlLexer();
        lexer.start(sqlText, 0, sqlText.length(), 0);

        while (Objects.nonNull(lexer.getTokenType())) {
            IElementType tokenType = lexer.getTokenType();
            if (tokenType == SqlToySqlTokenTypes.PARAMETER) {
                String tokenText = sqlText.substring(lexer.getTokenStart(), lexer.getTokenEnd());
                String name = stripLeadingColon(tokenText);
                if (!name.isEmpty()) {
                    unique.add(name);
                }
            }
            lexer.advance();
        }

        return new ArrayList<>(unique);
    }

    /**
     * 去掉参数 token 前导冒号。
     *
     * @param tokenText lexer 产出的参数文本，例如 {@code :staffIds}
     * @return 不含冒号的参数名
     */
    private static @NotNull String stripLeadingColon(@NotNull String tokenText) {
        if (tokenText.startsWith(":")) {
            return tokenText.substring(1);
        }
        return tokenText;
    }
}
