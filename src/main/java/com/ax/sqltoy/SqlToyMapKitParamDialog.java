package com.ax.sqltoy;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MapKit 参数多选对话框：默认全选，支持全选 / 全不选 / 反选。
 *
 * @author ax
 * @date 2026-12-05
 */
final class SqlToyMapKitParamDialog extends DialogWrapper {

    /**
     * 参数名到复选框组件的有序映射。
     */
    private final Map<String, JBCheckBox> checkBoxes = new LinkedHashMap<>();

    /**
     * 创建 MapKit 参数选择对话框，默认全选全部候选参数。
     *
     * @param project        当前项目
     * @param parameterNames 候选参数名（保序）
     */
    SqlToyMapKitParamDialog(@NotNull Project project, @NotNull List<String> parameterNames) {
        super(project, true);
        setTitle("选择 MapKit 参数");
        for (String name : parameterNames) {
            JBCheckBox checkBox = new JBCheckBox(name, true);
            checkBox.addChangeListener(e -> updateOkEnabled());
            checkBoxes.put(name, checkBox);
        }
        init();
        updateOkEnabled();
    }

    /**
     * 返回用户勾选且保持原顺序的参数名列表。
     *
     * @return 用户勾选且保持原顺序的参数名；取消时不应调用
     */
    @NotNull List<String> getSelectedParameterNames() {
        List<String> selected = new ArrayList<>();
        for (Map.Entry<String, JBCheckBox> entry : checkBoxes.entrySet()) {
            if (entry.getValue().isSelected()) {
                selected.add(entry.getKey());
            }
        }
        return selected;
    }

    /**
     * 构建对话框主体面板，包含参数复选框列表与快捷操作栏。
     *
     * @return 对话框中心组件
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        root.setPreferredSize(new Dimension(JBUI.scale(360), JBUI.scale(280)));

        root.add(new JBLabel("从 SQL 中检测到以下命名参数，请勾选本次要关联的项："), BorderLayout.NORTH);

        JPanel listPanel = new JPanel();
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
        listPanel.setBorder(JBUI.Borders.empty(4));
        for (JBCheckBox checkBox : checkBoxes.values()) {
            listPanel.add(checkBox);
            listPanel.add(Box.createVerticalStrut(JBUI.scale(2)));
        }
        root.add(new JBScrollPane(listPanel), BorderLayout.CENTER);

        JPanel toolbar = new JPanel();
        toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.X_AXIS));
        toolbar.setBorder(JBUI.Borders.emptyTop(4));

        JButton selectAll = new JButton("全选");
        selectAll.addActionListener(e -> setAllSelected(true));
        JButton selectNone = new JButton("全不选");
        selectNone.addActionListener(e -> setAllSelected(false));
        JButton invert = new JButton("反选");
        invert.addActionListener(e -> invertSelection());

        toolbar.add(selectAll);
        toolbar.add(Box.createHorizontalStrut(JBUI.scale(8)));
        toolbar.add(selectNone);
        toolbar.add(Box.createHorizontalStrut(JBUI.scale(8)));
        toolbar.add(invert);
        toolbar.add(Box.createHorizontalGlue());
        root.add(toolbar, BorderLayout.SOUTH);

        return root;
    }

    /**
     * 将全部参数复选框统一设为勾选或取消勾选。
     *
     * @param selected 是否勾选
     */
    private void setAllSelected(boolean selected) {
        for (JBCheckBox checkBox : checkBoxes.values()) {
            checkBox.setSelected(selected);
        }
        updateOkEnabled();
    }

    /**
     * 反转全部参数复选框的当前勾选状态。
     */
    private void invertSelection() {
        for (JBCheckBox checkBox : checkBoxes.values()) {
            checkBox.setSelected(!checkBox.isSelected());
        }
        updateOkEnabled();
    }

    /**
     * 根据当前是否至少勾选一个参数更新确定按钮可用状态。
     */
    private void updateOkEnabled() {
        setOKActionEnabled(!getSelectedParameterNames().isEmpty());
    }
}
