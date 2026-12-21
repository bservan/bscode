package dev.bscode.ui.repository;

import java.io.File;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.forge.CodeHost;
import dev.bscode.git.GitRemote;
import dev.bscode.git.GitService;
import dev.bscode.git.GitStatus;
import dev.bscode.git.RepositoryRef;
import dev.bscode.i18n.Messages;
import dev.bscode.project.Project;
import dev.bscode.project.ProjectStore;
import dev.bscode.ui.kit.Errors;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.util.StringConverter;
import javafx.util.Subscription;

/** The page's content. FX thread only. */
final class RepositoryView {

    private static final Messages MSG = Messages.of(RepositoryView.class);
    private static final int RECENT = 30;

    private final RepositoryPage page;
    private final VBox root;
    private final ComboBox<Project> projectBox = new ComboBox<>();
    private final Label where = Ui.wrap(Ui.caption(""));
    private final HBox info;
    private final StackPane content = new StackPane();
    private final Subscription languageSubscription;
    /** Reviews by pull request, kept while the page lives. */
    private final Map<String, Review> reviews = new HashMap<>();
    private final ObservableList<ModelChoice> models = FXCollections.observableArrayList();
    private final ObjectProperty<ModelChoice> model = new SimpleObjectProperty<>();

    private Repo repo;
    private ChangeRequestsTab requestsTab;
    private BranchesTab branchesTab;
    private IssuesTab issuesTab;
    private long resolveGeneration;
    private long modelGeneration;
    private Path wanted;
    private boolean disposed;

    RepositoryView(RepositoryPage page) {
        this.page = page;
        projectBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Project p) {
                return p == null ? "" : p.name();
            }

            @Override
            public Project fromString(String s) {
                return null;
            }
        });
        projectBox.setPromptText(MSG.get("repo.project.prompt"));
        projectBox.setMaxWidth(320);
        projectBox.setOnAction(e -> resolve());
        Button folder = Ui.iconButton(Icons.FOLDER, MSG.get("repo.folder"));
        folder.setTooltip(Texts.tooltip(MSG, "repo.folder"));
        folder.setOnAction(e -> chooseFolder(folder));
        Button refresh = Ui.iconButton(Icons.REFRESH, MSG.get("repo.refresh"));
        refresh.setTooltip(Texts.tooltip(MSG, "repo.refresh"));
        refresh.setOnAction(e -> {
            loadModels();
            resolve();
        });
        HBox header = new HBox(8, Texts.bind(Ui.title(""), MSG, "repo.title"), Ui.hspacer(), projectBox, folder, refresh);
        header.setAlignment(Pos.CENTER_LEFT);

        info = new HBox(8, where);
        info.setAlignment(Pos.CENTER_LEFT);
        VBox.setVgrow(content, Priority.ALWAYS);
        root = new VBox(10, header, info, content);
        root.setPadding(new Insets(24));

        languageSubscription = Texts.localeProperty().subscribe((before, now) -> {
            if (requestsTab != null) {
                requestsTab.refresh();
                branchesTab.refresh();
                issuesTab.refresh();
            }
        });
        loadProjects(null);
        loadModels();
    }

    Node root() {
        return root;
    }

    void dispose() {
        disposed = true;
        languageSubscription.unsubscribe();
        resolveGeneration++;
        closeTabs();
        reviews.values().forEach(Review::cancel);
    }

    /** Hosts, git or the project store came or went. */
    void servicesChanged() {
        if (disposed) {
            return;
        }
        if (projectBox.getItems().isEmpty()) {
            loadProjects(null);
        } else {
            resolve();
        }
    }

    /** Model servers or the agent came or went. */
    void modelsChanged() {
        if (!disposed) {
            loadModels();
        }
    }

    /** Shows this folder's repository (from another page, e.g. the chat's git badge). */
    void openFolder(Path folder) {
        wanted = folder.toAbsolutePath().normalize();
        for (Project p : projectBox.getItems()) {
            if (p.folder().equals(wanted)) {
                projectBox.setValue(p);
                resolve();
                return;
            }
        }
        loadProjects(wanted);
    }

    private void loadProjects(Path select) {
        ProjectStore store = page.projects();
        page.run(() -> {
            List<Project> list = store == null ? new ArrayList<>() : new ArrayList<>(store.recent(RECENT));
            if (select != null && list.stream().noneMatch(p -> p.folder().equals(select))) {
                list.add(0, store == null ? adHoc(select) : store.open(select));
            }
            return list;
        }, list -> {
            if (disposed) {
                return;
            }
            Project current = projectBox.getValue();
            projectBox.getItems().setAll(list);
            Path target = select != null ? select : current != null ? current.folder() : null;
            Project chosen = list.stream().filter(p -> p.folder().equals(target)).findFirst()
                    .orElse(list.isEmpty() ? null : list.getFirst());
            projectBox.setValue(chosen);
            resolve();
        }, e -> message(Views.error(MSG.get("repo.projects.failed", Errors.describe(e)))));
    }

    private static Project adHoc(Path folder) {
        Path name = folder.getFileName();
        return new Project(UUID.randomUUID().toString(), name == null ? folder.toString() : name.toString(), folder,
                Instant.now(), Instant.now());
    }

    private void chooseFolder(Node near) {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(MSG.get("repo.folder"));
        Project p = projectBox.getValue();
        if (p != null && p.folder().toFile().isDirectory()) {
            chooser.setInitialDirectory(p.folder().toFile());
        }
        File chosen = chooser.showDialog(near.getScene() == null ? null : near.getScene().getWindow());
        if (chosen != null) {
            openFolder(chosen.toPath());
        }
    }

    /** The chosen project's repository and the host serving it, found in the background. */
    private void resolve() {
        if (disposed) {
            return;
        }
        long g = ++resolveGeneration;
        Project project = projectBox.getValue();
        GitService git = page.git();
        List<CodeHost> hosts = page.hosts();
        if (project == null) {
            closeTabs();
            setWhere(null, null);
            message(card(MSG.get("repo.empty.title"), page.projects() == null ? MSG.get("repo.empty.nostore") : MSG.get("repo.empty")));
            return;
        }
        if (git == null) {
            closeTabs();
            message(card(MSG.get("repo.nogit.title"), MSG.get("repo.nogit")));
            return;
        }
        page.run(() -> git.status(project.folder()), status -> {
            if (g != resolveGeneration) {
                return;
            }
            show(project, status, hosts);
        }, e -> {
            if (g == resolveGeneration) {
                closeTabs();
                message(Views.error(MSG.get("repo.git.failed", Errors.describe(e))));
            }
        });
    }

    private void show(Project project, Optional<GitStatus> status, List<CodeHost> hosts) {
        if (status.isEmpty()) {
            closeTabs();
            setWhere(null, null);
            message(card(MSG.get("repo.notgit.title"), MSG.get("repo.notgit", project.folder())));
            return;
        }
        GitStatus s = status.get();
        Optional<GitRemote> remote = s.mainRemote();
        Optional<RepositoryRef> ref = remote.flatMap(GitRemote::repository);
        if (ref.isEmpty()) {
            closeTabs();
            setWhere(null, null);
            message(card(MSG.get("repo.noremote.title"), remote.isEmpty() ? MSG.get("repo.noremote")
                    : MSG.get("repo.remote.unknown", remote.get().url())));
            return;
        }
        Optional<CodeHost> host = Hosts.serving(ref.get(), hosts);
        if (host.isEmpty()) {
            closeTabs();
            setWhere(ref.get(), null);
            message(noHost(ref.get()));
            return;
        }
        Repo next = new Repo(ref.get(), host.get(), s.root(), s.branch());
        setWhere(ref.get(), host.get());
        if (next.equals(repo) && requestsTab != null) {
            requestsTab.reload();
            branchesTab.reload();
            issuesTab.reload();
            return;
        }
        closeTabs();
        repo = next;
        requestsTab = new ChangeRequestsTab(page, next, models, model, reviews);
        branchesTab = new BranchesTab(page, next);
        issuesTab = new IssuesTab(page, next);
        TabPane tabs = new TabPane(
                new Tab(next.gitLab() ? MSG.get("repo.tab.merge.requests") : MSG.get("repo.tab.pull.requests"),
                        requestsTab.root()),
                new Tab(MSG.get("repo.tab.branches"), branchesTab.root()),
                new Tab(MSG.get("repo.tab.issues"), issuesTab.root()));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        content.getChildren().setAll(tabs);
    }

    private void setWhere(RepositoryRef ref, CodeHost host) {
        info.getChildren().setAll(where);
        if (ref == null) {
            where.setText("");
            return;
        }
        where.setText(host == null ? MSG.get("repo.where.nohost", ref.path(), ref.host())
                : MSG.get("repo.where", ref.path(), ref.host(), host.name()));
        Button open = Views.openButton(ref.webUri(), MSG.get("repo.open.web"));
        info.getChildren().addAll(Ui.hspacer(), open);
        if (host != null && page.canOpenSettings()) {
            Button settings = Ui.iconButton(Icons.SETTINGS, MSG.get("repo.host.settings"));
            settings.setTooltip(new Tooltip(MSG.get("repo.host.settings")));
            settings.setOnAction(e -> page.openSettings(host, null));
            info.getChildren().add(settings);
        }
    }

    private Node noHost(RepositoryRef ref) {
        VBox card = card(MSG.get("repo.nohost.title", ref.host()), MSG.get("repo.nohost", ref.host()));
        if (page.canOpenSettings()) {
            HBox buttons = new HBox(8);
            for (String pid : Hosts.pidsFor(ref.host())) {
                Button add = Ui.primary(pid.equals(Hosts.GITLAB_PID) ? MSG.get("repo.add.gitlab") : MSG.get("repo.add.github"));
                add.setOnAction(e -> page.openSettings(null, pid));
                buttons.getChildren().add(add);
            }
            card.getChildren().add(buttons);
        }
        return card;
    }

    private static VBox card(String title, String text) {
        VBox card = Ui.card(Ui.heading(title), Ui.wrap(Ui.text(text)));
        card.setMaxWidth(640);
        return card;
    }

    private void message(Node node) {
        VBox box = new VBox(node);
        box.setAlignment(Pos.TOP_LEFT);
        content.getChildren().setAll(box);
    }

    private void closeTabs() {
        if (requestsTab != null) {
            requestsTab.dispose();
            branchesTab.dispose();
            issuesTab.dispose();
        }
        requestsTab = null;
        branchesTab = null;
        issuesTab = null;
        repo = null;
    }

    /** Every model of every model server, for the review. */
    private void loadModels() {
        long g = ++modelGeneration;
        List<ModelProvider> providers = page.providers();
        page.run(() -> {
            List<ModelChoice> list = new ArrayList<>();
            for (ModelProvider p : providers) {
                try {
                    for (ModelInfo m : p.listModels()) {
                        list.add(new ModelChoice(new ModelRef(p.id(), m.modelId()), p.displayName() + " · " + m.displayName()));
                    }
                } catch (Exception e) {
                    // that server is down: its models are left out (the chat says why)
                }
            }
            return list;
        }, list -> {
            if (g != modelGeneration || disposed) {
                return;
            }
            ModelChoice before = model.get();
            models.setAll(list);
            model.set(list.stream().filter(m -> before != null && m.ref().equals(before.ref())).findFirst()
                    .orElse(list.isEmpty() ? null : list.getFirst()));
        }, e -> { });
    }
}
