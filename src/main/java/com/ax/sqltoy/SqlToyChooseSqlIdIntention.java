package com.ax.sqltoy;

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiJavaToken;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 在高置信 sqlId 字面量上弹出可搜索列表，选取后替换字符串。
 * <p>
 * 触发位置：DAO 白名单方法首参，或变量 / 形参名（忽略大小写）包含 {@code SqlId}。
 *
 * @author ax
 * @date 2026-12-05
 */
public final class SqlToyChooseSqlIdIntention extends PsiElementBaseIntentionAction {

    @Override
    public @NotNull String getText() {
        return "选择 SqlToy sqlId…";
    }

    @Override
    public @NotNull String getFamilyName() {
        return "SqlToy sqlId";
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        return resolveLiteral(element) != null;
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        Prepared prepared = ReadAction.compute(() -> {
            PsiLiteralExpression literal = resolveLiteral(element);
            if (literal == null || !literal.isValid()) {
                return null;
            }
            List<SqlToySqlIdXmlResolver.SqlIdTarget> targets =
                    SqlToySqlIdXmlResolver.findAllTargets(project);
            if (targets.isEmpty()) {
                return null;
            }
            String current = "";
            Object value = literal.getValue();
            if (value instanceof String text) {
                current = text;
            }
            return new Prepared(
                    SmartPointerManager.getInstance(project).createSmartPsiElementPointer(literal),
                    List.copyOf(targets),
                    current
            );
        });
        if (prepared == null) {
            return;
        }

        SqlToySqlIdChooserDialog dialog = new SqlToySqlIdChooserDialog(
                project,
                prepared.targets(),
                prepared.currentSqlId()
        );
        if (!dialog.showAndGet()) {
            return;
        }

        String selected = dialog.getSelectedSqlId();
        if (selected == null || selected.isEmpty()) {
            return;
        }

        WriteCommandAction.runWriteCommandAction(project, getFamilyName(), null, () -> {
            PsiLiteralExpression literal = prepared.literalPointer().getElement();
            if (literal == null || !literal.isValid()) {
                return;
            }
            PsiElementFactory factory = JavaPsiFacade.getElementFactory(project);
            PsiExpression replacement = factory.createExpressionFromText(
                    "\"" + escapeJavaString(selected) + "\"",
                    literal
            );
            literal.replace(replacement);
        });
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    /**
     * 解析可选取的 sqlId 字符串字面量。
     *
     * @param element 光标 PSI
     * @return 字面量；不可用时 null
     */
    private static @Nullable PsiLiteralExpression resolveLiteral(@NotNull PsiElement element) {
        PsiLiteralExpression literal = null;
        if (element instanceof PsiJavaToken && element.getParent() instanceof PsiLiteralExpression parent) {
            literal = parent;
        } else if (element instanceof PsiLiteralExpression candidate) {
            literal = candidate;
        } else if (element.getParent() instanceof PsiLiteralExpression parent) {
            literal = parent;
        }
        if (literal == null) {
            return null;
        }
        Object value = literal.getValue();
        if (!(value instanceof String)) {
            return null;
        }
        if (!SqlToyJavaSqlIdResolver.isChoosableSqlIdLiteral(literal)) {
            return null;
        }
        return literal;
    }

    /**
     * 转义写入 Java 字符串字面量的内容。
     *
     * @param value 原始 sqlId
     * @return 转义后的内容（不含两侧引号）
     */
    private static @NotNull String escapeJavaString(@NotNull String value) {
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private record Prepared(
            @NotNull SmartPsiElementPointer<PsiLiteralExpression> literalPointer,
            @NotNull List<SqlToySqlIdXmlResolver.SqlIdTarget> targets,
            @NotNull String currentSqlId
    ) {
    }
}
