package com.ax.sqltoy;

import com.intellij.codeInsight.highlighting.TooltipLinkHandler;
import com.intellij.codeInsight.hint.HintManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.ui.JBColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;

/**
 * 处理 SQL 预览悬浮提示中的「生成 MapKit」链接。
 *
 * @author ax
 * @date 2026-12-05
 */
public final class SqlToyGenerateMapKitTooltipLinkHandler extends TooltipLinkHandler {

    /**
     * 与 {@code plugin.xml} 中 {@code codeInsight.linkHandler} 注册保持一致的链接前缀。
     */
    static final String LINK_PREFIX = "#sqltoy-mapkit/";

    /**
     * 浅色主题下 MapKit 图标的 Data URI。
     */
    private static final String LIGHT_MAPKIT_ICON_DATA_URI =
            createMapKitIconDataUri(new Color(0x4E, 0x51, 0x57));

    /**
     * 深色主题下 MapKit 图标的 Data URI。
     */
    private static final String DARK_MAPKIT_ICON_DATA_URI =
            createMapKitIconDataUri(new Color(0xCE, 0xD0, 0xD6));

    /**
     * 获取适配当前 IDE 明暗主题的 MapKit 图标 Data URI。
     *
     * @return {@code data:image/png;base64,...} 图标地址
     */
    static @NotNull String getMapKitIconDataUri() {
        return JBColor.isBright() ? LIGHT_MAPKIT_ICON_DATA_URI : DARK_MAPKIT_ICON_DATA_URI;
    }

    /**
     * 构造生成 MapKit 链接的 {@code href}。
     *
     * @param sqlId         目标 sqlId
     * @param literalOffset sqlId 字面量在文档中的起始偏移
     * @return 带前缀的链接地址
     */
    static @NotNull String buildMapKitHref(@NotNull String sqlId, int literalOffset) {
        return LINK_PREFIX
                + URLEncoder.encode(sqlId, StandardCharsets.UTF_8)
                + "/"
                + literalOffset;
    }

    /**
     * 响应悬浮提示内「生成 MapKit」点击：按偏移定位 sqlId 并弹出选参生成。
     *
     * @param refSuffix 去掉前缀后的 {@code encodedSqlId/offset}
     * @param editor    当前编辑器
     * @return 已处理并关闭提示时返回 true
     */
    @Override
    public boolean handleLink(@NotNull String refSuffix, @NotNull Editor editor) {
        ParsedLink parsed = parseRefSuffix(refSuffix);
        if (Objects.isNull(parsed)) {
            return false;
        }

        Project project = editor.getProject();
        if (Objects.isNull(project) || project.isDisposed()) {
            return false;
        }

        SmartPsiElementPointer<PsiElement> pointer = ReadAction.compute(() -> {
            PsiDocumentManager documentManager = PsiDocumentManager.getInstance(project);
            documentManager.commitDocument(editor.getDocument());
            PsiFile psiFile = documentManager.getPsiFile(editor.getDocument());
            if (Objects.isNull(psiFile)) {
                return null;
            }

            int offset = parsed.literalOffset();
            if (offset < 0 || offset >= editor.getDocument().getTextLength()) {
                return null;
            }

            PsiElement element = psiFile.findElementAt(offset);
            if (Objects.isNull(element)) {
                return null;
            }
            return SmartPointerManager.getInstance(project).createSmartPsiElementPointer(element);
        });

        if (Objects.isNull(pointer)) {
            showHint(editor, "无法定位 sqlId");
            return true;
        }

        // handleLink 返回后 tooltip 会关闭；延后一拍再弹对话框，避免焦点被回收。
        SwingUtilities.invokeLater(() -> {
            if (editor.isDisposed() || project.isDisposed()) {
                return;
            }
            PsiElement element = ReadAction.compute(pointer::getElement);
            if (Objects.isNull(element)) {
                showHint(editor, "无法定位 sqlId");
                return;
            }
            boolean generated = SqlToyGenerateMapKitIntention.generateFromElement(project, element);
            if (!generated) {
                showHint(editor, "当前 sqlId 无法生成 MapKit（SQL 需含命名参数，且位于方法体内可插入语句处）");
            }
        });
        return true;
    }

    /**
     * 解析 {@code encodedSqlId/offset}。
     *
     * @param refSuffix 链接后缀
     * @return 解析结果；格式非法时 null
     */
    private static @Nullable ParsedLink parseRefSuffix(@NotNull String refSuffix) {
        int slash = refSuffix.lastIndexOf('/');
        if (slash <= 0 || slash >= refSuffix.length() - 1) {
            return null;
        }

        String encodedSqlId = refSuffix.substring(0, slash);
        String offsetText = refSuffix.substring(slash + 1);
        try {
            String sqlId = URLDecoder.decode(encodedSqlId, StandardCharsets.UTF_8);
            int offset = Integer.parseInt(offsetText);
            if (sqlId.isEmpty() || offset < 0) {
                return null;
            }
            return new ParsedLink(sqlId, offset);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * 在编辑器中延迟弹出轻量提示信息。
     *
     * @param editor  当前编辑器
     * @param message 提示文案
     */
    private static void showHint(@NotNull Editor editor, @NotNull String message) {
        SwingUtilities.invokeLater(() -> {
            if (!editor.isDisposed()) {
                HintManager.getInstance().showInformationHint(editor, message);
            }
        });
    }

    /**
     * 悬浮链接参数解析结果。
     *
     * @param sqlId         解码后的 sqlId
     * @param literalOffset sqlId 字面量在文档中的起始偏移量
     */
    private record ParsedLink(@NotNull String sqlId, int literalOffset) {
    }

    /**
     * 绘制 2x 高清（36x36）花括号 Map 图标并编码为 PNG Data URI。
     *
     * @param strokeColor 图标线条颜色
     * @return PNG Base64 Data URI
     */
    private static @NotNull String createMapKitIconDataUri(@NotNull Color strokeColor) {
        BufferedImage image = new BufferedImage(36, 36, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(strokeColor);
            graphics.setStroke(new BasicStroke(2.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

            // 左花括号 {
            Path2D.Float leftBrace = new Path2D.Float();
            leftBrace.moveTo(14.0f, 5.0f);
            leftBrace.curveTo(8.5f, 5.0f, 8.5f, 12.0f, 8.5f, 14.5f);
            leftBrace.curveTo(8.5f, 16.5f, 6.5f, 18.0f, 6.5f, 18.0f);
            leftBrace.curveTo(6.5f, 18.0f, 8.5f, 19.5f, 8.5f, 21.5f);
            leftBrace.curveTo(8.5f, 24.0f, 8.5f, 31.0f, 14.0f, 31.0f);
            graphics.draw(leftBrace);

            // 右花括号 }
            Path2D.Float rightBrace = new Path2D.Float();
            rightBrace.moveTo(22.0f, 5.0f);
            rightBrace.curveTo(27.5f, 5.0f, 27.5f, 12.0f, 27.5f, 14.5f);
            rightBrace.curveTo(27.5f, 16.5f, 29.5f, 18.0f, 29.5f, 18.0f);
            rightBrace.curveTo(29.5f, 18.0f, 27.5f, 19.5f, 27.5f, 21.5f);
            rightBrace.curveTo(27.5f, 24.0f, 27.5f, 31.0f, 22.0f, 31.0f);
            graphics.draw(rightBrace);

            // 中间两条短横，暗示 key/value
            graphics.drawLine(13, 13, 23, 13);
            graphics.drawLine(13, 23, 23, 23);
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
