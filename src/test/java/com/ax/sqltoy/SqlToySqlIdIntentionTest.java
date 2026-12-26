package com.ax.sqltoy;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.DialogWrapperPeer;
import com.intellij.openapi.ui.DialogWrapperPeerFactory;
import com.intellij.openapi.ui.impl.DialogWrapperPeerFactoryImpl;
import com.intellij.openapi.ui.impl.DialogWrapperPeerImpl;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public class SqlToySqlIdIntentionTest extends BasePlatformTestCase {

    private int dialogCount;

    public void testChoosingSqlIdWithoutCandidatesLeavesLiteralUnchanged() {
        myFixture.configureByText("Query.java", "class Query { String sqlId = \"<caret>missing_query\"; }");
        PsiElement element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        SqlToyChooseSqlIdIntention intention = new SqlToyChooseSqlIdIntention();
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), element));

        intention.invoke(getProject(), myFixture.getEditor(), element);

        myFixture.checkResult("class Query { String sqlId = \"missing_query\"; }");
    }

    public void testUnresolvedMapKitTargetLeavesSourceUnchangedFromBothEntryPoints() {
        String source = "class Query { void run() { String sqlId = \"missing_query\"; } }";
        myFixture.configureByText("Query.java", source);
        int offset = source.indexOf("\"missing_query\"");
        PsiElement element = myFixture.getFile().findElementAt(offset);
        assertNotNull(element);
        assertFalse(SqlToyGenerateMapKitIntention.generateFromElement(getProject(), element));
        myFixture.checkResult(source);

        SqlToyGenerateMapKitTooltipLinkHandler handler = new SqlToyGenerateMapKitTooltipLinkHandler();
        assertTrue(handler.handleLink("missing_query/" + offset, myFixture.getEditor()));
        awaitTooltip();
        myFixture.checkResult(source);
    }

    public void testMapKitTooltipGeneratesInWriteSafeContext() {
        String source = configureMapKit(DialogWrapper.OK_EXIT_CODE);
        clickMapKit(source, "user_detail");
        awaitTooltip();

        assertEquals(1, dialogCount);
        String generated = myFixture.getFile().getText();
        assertTrue(generated, generated.contains("MapKit.keys(\"id\").values(null /* id */)"));
        assertTrue(generated.contains("find(\"user_detail\", existing)"));
    }

    public void testCancellingMapKitTooltipDoesNotWrite() {
        String source = configureMapKit(DialogWrapper.CANCEL_EXIT_CODE);
        clickMapKit(source, "user_detail");
        awaitTooltip();

        assertEquals(1, dialogCount);
        myFixture.checkResult(source);
    }

    public void testChangedDocumentExpiresPendingMapKitTooltip() {
        String source = configureMapKit(DialogWrapper.OK_EXIT_CODE);
        clickMapKit(source, "user_detail");
        WriteCommandAction.runWriteCommandAction(getProject(),
                () -> myFixture.getEditor().getDocument().insertString(0, "// edited\n"));
        awaitTooltip();

        assertEquals(0, dialogCount);
        myFixture.checkResult("// edited\n" + source);
    }

    public void testMapKitTooltipRejectsDifferentSqlIdAtSameOffset() {
        String source = configureMapKit(DialogWrapper.OK_EXIT_CODE);
        clickMapKit(source, "old_sql_id");
        awaitTooltip();

        assertEquals(0, dialogCount);
        myFixture.checkResult(source);
    }

    private String configureMapKit(int exitCode) {
        myFixture.addFileToProject("sql/user.sql.xml",
                "<sqltoy><sql id=\"user_detail\"><value>SELECT name FROM users WHERE id = :id</value></sql></sqltoy>");
        String source = "class Query { void run(Object existing) { find(\"user_detail\", existing); } }";
        myFixture.configureByText("Query.java", source);
        // 只替代模态窗口的用户操作，保留真实的后台读操作、EDT 回调与 PSI 写入检查。
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DialogWrapperPeerFactory.class,
                new DialogWrapperPeerFactoryImpl() {
                    @Override
                    public DialogWrapperPeer createPeer(DialogWrapper dialog, Project project, boolean canBeParent,
                                                        DialogWrapper.IdeModalityType modality) {
                        if (!(dialog instanceof SqlToyMapKitParamDialog mapKit)) {
                            return super.createPeer(dialog, project, canBeParent, modality);
                        }
                        return new DialogWrapperPeerImpl(dialog, project, canBeParent, modality) {
                            @Override
                            public boolean isModal() {
                                return true;
                            }

                            @Override
                            public CompletableFuture<?> show() {
                                assertTrue(ApplicationManager.getApplication().isDispatchThread());
                                assertEquals(List.of("id"), mapKit.getSelectedParameterNames());
                                dialogCount++;
                                dialog.close(exitCode);
                                return CompletableFuture.completedFuture(null);
                            }
                        };
                    }
                }, getTestRootDisposable());
        return source;
    }

    private void clickMapKit(String source, String sqlId) {
        int offset = source.indexOf("\"user_detail\"");
        assertTrue(new SqlToyGenerateMapKitTooltipLinkHandler().handleLink(sqlId + "/" + offset, myFixture.getEditor()));
    }

    private void awaitTooltip() {
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }
}
