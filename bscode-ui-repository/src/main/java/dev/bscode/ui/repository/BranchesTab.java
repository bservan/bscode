package dev.bscode.ui.repository;

import dev.bscode.forge.Branch;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import dev.bscode.ui.kit.Ui.Tone;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** The repository's branches; the one checked out here is marked. Double-click opens one on the host. */
final class BranchesTab {

    private static final Messages MSG = Messages.of(BranchesTab.class);
    private static final int MAX = 100;

    private final RepositoryPage page;
    private final Repo repo;
    private final ListView<Branch> list = new ListView<>();
    private final Label status = Ui.wrap(Ui.caption(""));
    private final VBox root;
    private long generation;

    BranchesTab(RepositoryPage page, Repo repo) {
        this.page = page;
        this.repo = repo;
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(Branch b, boolean empty) {
                super.updateItem(b, empty);
                setGraphic(empty || b == null ? null : cell(b));
            }
        });
        list.setPlaceholder(Texts.bind(Ui.caption(""), MSG, "repo.none"));
        list.setOnMouseClicked(e -> {
            Branch b = list.getSelectionModel().getSelectedItem();
            if (e.getClickCount() == 2 && b != null && b.webUri() != null) {
                Views.open(b.webUri().toString());
            }
        });
        VBox.setVgrow(list, Priority.ALWAYS);
        root = new VBox(8, status, list);
        root.setPadding(new Insets(8, 0, 0, 0));
        reload();
    }

    Node root() {
        return root;
    }

    private Node cell(Branch b) {
        HBox row = new HBox(8, Ui.mono(b.name()));
        if (b.isDefault()) {
            row.getChildren().add(Ui.badge(MSG.get("branch.default"), Tone.ACCENT));
        }
        if (b.isProtected()) {
            row.getChildren().add(Ui.badge(MSG.get("branch.protected"), Tone.WARNING));
        }
        if (b.name().equals(repo.localBranch())) {
            row.getChildren().add(Ui.badge(MSG.get("branch.checked.out"), Tone.SUCCESS));
        }
        row.getChildren().addAll(Ui.hspacer(), Ui.mono(b.shortHead()));
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(4, 2, 4, 2));
        if (b.webUri() != null) {
            Tooltip.install(row, new Tooltip(MSG.get("branch.open")));
        }
        return row;
    }

    void reload() {
        long g = ++generation;
        status.setText(MSG.get("repo.loading"));
        status.getStyleClass().remove(Styles.TEXT_DANGER);
        page.run(() -> repo.host().branches(repo.ref().path(), MAX), branches -> {
            if (g == generation) {
                list.getItems().setAll(branches);
                status.setText(MSG.get("branch.count", branches.size()));
            }
        }, e -> {
            if (g == generation) {
                status.setText(Views.problem(repo.host().name(), e));
                status.getStyleClass().add(Styles.TEXT_DANGER);
            }
        });
    }

    void refresh() {
        list.refresh();
    }

    void dispose() {
        generation++;
    }
}
