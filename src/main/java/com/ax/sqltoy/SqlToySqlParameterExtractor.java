package com.ax.sqltoy;

import com.intellij.lexer.Lexer;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 从 SqlToy SQL 文本中抽取命名参数（{@code :paramName}），保序去重。
 * <p>
 * {@code :staffIds[i]} 在词法上拆成 {@code :staffIds} 与下标，因此结果为 {@code staffIds}。
 * <p>
 * 对 {@code <cache-arg param="staffName" alias-name="staffIds"/>}，生成 MapKit 时应把
 * SQL 中的 {@code staffIds} 替换为实际入参 {@code staffName}。
 *
 * @author ax
 * @date 2026-12-05
 */
final class SqlToySqlParameterExtractor {

    /**
     * 工具类，不需要创建实例。
     */
    private SqlToySqlParameterExtractor() {
    }

    /**
     * 抽取 SQL 中出现的命名参数名（不含冒号）。
     *
     * @param sqlText SQL 纯文本
     * @return 保序去重后的参数名列表
     */
    static @NotNull List<String> extractParameterNames(@NotNull String sqlText) {
        return extractParameterNames(sqlText, null);
    }

    static @NotNull List<String> extractParameterNames(@NotNull String sqlText, @Nullable String definitionId) {
        if (sqlText.isEmpty()) {
            return List.of();
        }

        Set<String> unique = new LinkedHashSet<>();
        Lexer lexer = new SqlToySqlLexer(definitionId);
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
     * 抽取 MapKit 用参数名：先取 SQL 中的 {@code :param}，再按 cache-arg 把 alias-name 替换为 param。
     *
     * @param sqlText      SQL 纯文本
     * @param aliasToParam {@code alias-name -> param}；无映射时原样返回 SQL 参数
     * @return 保序去重后的入参名列表
     */
    static @NotNull List<String> extractMapKitParameterNames(
            @NotNull String sqlText,
            @NotNull Map<String, String> aliasToParam
    ) {
        return extractMapKitParameterNames(sqlText, aliasToParam, null);
    }

    static @NotNull List<String> extractMapKitParameterNames(
            @NotNull String sqlText,
            @NotNull Map<String, String> aliasToParam,
            @Nullable String definitionId
    ) {
        return applyCacheArgAliases(extractParameterNames(sqlText, definitionId), aliasToParam);
    }

    /**
     * 将 SQL 参数名中的 cache-arg {@code alias-name} 替换为实际 {@code param}。
     * <p>
     * 匹配忽略大小写；替换后再次保序去重。无命中映射的参数保持不变。
     *
     * @param parameterNames SQL 中抽出的参数名
     * @param aliasToParam   {@code alias-name -> param}
     * @return 替换后的参数名列表
     */
    static @NotNull List<String> applyCacheArgAliases(
            @NotNull List<String> parameterNames,
            @NotNull Map<String, String> aliasToParam
    ) {
        if (parameterNames.isEmpty() || aliasToParam.isEmpty()) {
            return List.copyOf(parameterNames);
        }

        Map<String, String> lookup = new HashMap<>();
        for (Map.Entry<String, String> entry : aliasToParam.entrySet()) {
            String alias = entry.getKey();
            String param = entry.getValue();
            if (Objects.isNull(alias) || alias.isBlank() || Objects.isNull(param) || param.isBlank()) {
                continue;
            }
            lookup.put(alias.trim().toLowerCase(Locale.ROOT), param.trim());
        }
        if (lookup.isEmpty()) {
            return List.copyOf(parameterNames);
        }

        Set<String> unique = new LinkedHashSet<>();
        for (String name : parameterNames) {
            String replacement = lookup.get(name.toLowerCase(Locale.ROOT));
            unique.add(Objects.nonNull(replacement) ? replacement : name);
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
