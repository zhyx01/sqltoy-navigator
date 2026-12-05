package com.ax.sqltoy;

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiDeclarationStatement;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 在 Java sqlId 上生成 MapKit 参数 Map：弹窗勾选参数后插入代码并接到 DAO 第二参。
 *
 * @author ax
 * @date 2026-12-05
 */
public final class SqlToyGenerateMapKitIntention extends PsiElementBaseIntentionAction {

    private static final String MAP_KIT_FQN = "org.sagacity.sqltoy.model.MapKit";

    @Override
    public @NotNull String getText() {
        return "生成 MapKit 参数…";
    }

    @Override
    public @NotNull String getFamilyName() {
        return "SqlToy MapKit";
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        Context context = resolveContext(element);
        return context != null && !context.parameterNames().isEmpty();
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        generateFromElement(project, element);
    }

    /**
     * 从给定 PSI（通常为 sqlId 字面量或其内部 token）弹窗生成 MapKit。
     *
     * @param project 当前项目
     * @param element 锚点 PSI
     * @return 用户确认并成功写入代码时返回 true；不可用或取消时返回 false
     */
    static boolean generateFromElement(@NotNull Project project, @NotNull PsiElement element) {
        // 从 tooltip / EDT 回调进入时未必已在 read-action 中，PSI 解析必须包一层。
        PreparedGeneration prepared = ReadAction.compute(() -> {
            if (!element.isValid()) {
                return null;
            }
            Context context = resolveContext(element);
            if (context == null || context.parameterNames().isEmpty()) {
                return null;
            }
            SmartPointerManager pointerManager = SmartPointerManager.getInstance(project);
            return new PreparedGeneration(
                    pointerManager.createSmartPsiElementPointer(context.literal()),
                    pointerManager.createSmartPsiElementPointer(context.methodCall()),
                    List.copyOf(context.parameterNames())
            );
        });
        if (prepared == null) {
            return false;
        }

        SqlToyMapKitParamDialog dialog = new SqlToyMapKitParamDialog(project, prepared.parameterNames());
        if (!dialog.showAndGet()) {
            return false;
        }

        List<String> selected = dialog.getSelectedParameterNames();
        if (selected.isEmpty()) {
            return false;
        }

        WriteCommandAction.runWriteCommandAction(project, "SqlToy MapKit", null, () -> {
            PsiLiteralExpression literal = prepared.literalPointer().getElement();
            PsiMethodCallExpression methodCall = prepared.methodCallPointer().getElement();
            if (literal == null || methodCall == null || !literal.isValid() || !methodCall.isValid()) {
                return;
            }
            insertMapKit(project, new Context(literal, methodCall, prepared.parameterNames()), selected);
        });
        return true;
    }

    @Override
    public boolean startInWriteAction() {
        // 需要先弹对话框，不能在 write action 里阻塞 UI。
        return false;
    }

    /**
     * 解析光标处 sqlId 对应的方法调用与参数列表。
     *
     * @param element 光标 PSI
     * @return 上下文；不可用时 null
     */
    private static Context resolveContext(@NotNull PsiElement element) {
        PsiLiteralExpression literal = SqlToyJavaSqlIdResolver.getSqlIdLiteral(element);
        if (literal == null && element instanceof PsiLiteralExpression candidate) {
            if (SqlToyJavaSqlIdResolver.getSqlId(candidate) != null) {
                literal = candidate;
            }
        }
        if (literal == null && element.getParent() instanceof PsiLiteralExpression parentLiteral) {
            if (SqlToyJavaSqlIdResolver.getSqlId(parentLiteral) != null) {
                literal = parentLiteral;
            }
        }
        if (literal == null) {
            return null;
        }

        String sqlId = SqlToyJavaSqlIdResolver.getSqlId(literal);
        if (sqlId == null) {
            return null;
        }

        PsiMethodCallExpression methodCall = SqlToyJavaSqlIdResolver.getSqlIdMethodCall(literal);
        if (methodCall == null) {
            return null;
        }

        List<SqlToySqlIdXmlResolver.SqlIdTarget> targets =
                SqlToySqlIdXmlResolver.findDialectTargets(element.getProject(), sqlId);
        if (targets.isEmpty()) {
            return null;
        }

        List<String> parameterNames = SqlToySqlParameterExtractor.extractParameterNames(targets.get(0).sqlText());
        if (parameterNames.isEmpty()) {
            return null;
        }

        return new Context(literal, methodCall, parameterNames);
    }

    /**
     * 插入 MapKit 声明并尽量把 DAO 第二参接到该变量。
     *
     * @param project  当前项目
     * @param context  sqlId 上下文
     * @param selected 用户勾选的参数名
     */
    private static void insertMapKit(
            @NotNull Project project,
            @NotNull Context context,
            @NotNull List<String> selected
    ) {
        PsiMethodCallExpression methodCall = context.methodCall();
        if (!methodCall.isValid()) {
            return;
        }

        PsiStatement hostStatement = PsiTreeUtil.getParentOfType(methodCall, PsiStatement.class);
        if (hostStatement == null || !(hostStatement.getParent() instanceof PsiCodeBlock codeBlock)) {
            return;
        }

        String varName = allocateVariableName(codeBlock);
        PsiElementFactory factory = JavaPsiFacade.getElementFactory(project);
        String statementText = buildMapKitStatement(varName, selected);
        PsiStatement mapKitStatement = factory.createStatementFromText(statementText, hostStatement);
        PsiElement inserted = codeBlock.addBefore(mapKitStatement, hostStatement);
        JavaCodeStyleManager.getInstance(project).shortenClassReferences(inserted);

        wireSecondArgument(factory, methodCall, varName);
    }

    /**
     * 将 DAO 调用第二参设置为生成的变量；缺失则追加，复杂表达式则跳过。
     *
     * @param factory    PSI 工厂
     * @param methodCall DAO 方法调用
     * @param varName    变量名
     */
    private static void wireSecondArgument(
            @NotNull PsiElementFactory factory,
            @NotNull PsiMethodCallExpression methodCall,
            @NotNull String varName
    ) {
        PsiExpressionList argumentList = methodCall.getArgumentList();
        PsiExpression[] args = argumentList.getExpressions();
        PsiExpression varExpression = factory.createExpressionFromText(varName, methodCall);

        if (args.length == 1) {
            argumentList.add(varExpression);
            return;
        }

        if (args.length >= 2) {
            PsiExpression second = args[1];
            if (second instanceof PsiReferenceExpression || second instanceof PsiLiteralExpression) {
                second.replace(varExpression);
            }
        }
    }

    /**
     * 构建 MapKit 赋值语句文本（使用 FQN，随后 shorten）。
     *
     * @param varName    变量名
     * @param paramNames 参数名
     * @return Java 语句文本
     */
    private static @NotNull String buildMapKitStatement(
            @NotNull String varName,
            @NotNull List<String> paramNames
    ) {
        String keys = paramNames.stream()
                .map(name -> "\"" + name + "\"")
                .collect(Collectors.joining(", "));
        String values = paramNames.stream()
                .map(name -> "null /* " + name + " */")
                .collect(Collectors.joining(", "));
        return "final var " + varName + " = " + MAP_KIT_FQN + ".keys(" + keys + ")"
                + ".values(" + values + ");";
    }

    /**
     * 在代码块内分配不冲突的 {@code params} 变量名。
     *
     * @param codeBlock 宿主代码块
     * @return 可用变量名
     */
    private static @NotNull String allocateVariableName(@NotNull PsiCodeBlock codeBlock) {
        Set<String> declared = new HashSet<>();
        for (PsiDeclarationStatement declaration :
                PsiTreeUtil.findChildrenOfType(codeBlock, PsiDeclarationStatement.class)) {
            for (PsiElement element : declaration.getDeclaredElements()) {
                if (element instanceof PsiLocalVariable variable) {
                    declared.add(variable.getName());
                }
            }
        }

        if (!declared.contains("params")) {
            return "params";
        }
        int index = 2;
        while (declared.contains("params" + index)) {
            index++;
        }
        return "params" + index;
    }

    /**
     * Intention 解析结果。
     *
     * @param literal         sqlId 字面量
     * @param methodCall      DAO 方法调用
     * @param parameterNames  SQL 中的全部命名参数
     */
    private record Context(
            @NotNull PsiLiteralExpression literal,
            @NotNull PsiMethodCallExpression methodCall,
            @NotNull List<String> parameterNames
    ) {
    }

    /**
     * 弹窗前在 read-action 中固化的生成上下文（SmartPointer 跨对话框存活）。
     *
     * @param literalPointer    sqlId 字面量指针
     * @param methodCallPointer DAO 方法调用指针
     * @param parameterNames    SQL 命名参数
     */
    private record PreparedGeneration(
            @NotNull SmartPsiElementPointer<PsiLiteralExpression> literalPointer,
            @NotNull SmartPsiElementPointer<PsiMethodCallExpression> methodCallPointer,
            @NotNull List<String> parameterNames
    ) {
    }
}
