package dev.bscode.ui.chat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import dev.bscode.i18n.Messages;
import dev.bscode.api.agent.AgentService;
import dev.bscode.conversation.ConversationStore;
import dev.bscode.git.GitService;
import dev.bscode.project.ProjectStore;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.ui.Navigator;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.ui.kit.Icons;
import javafx.scene.Node;

/** The chat page. */
@Component(service = UiContribution.class)
public class ChatPage implements UiContribution {

    private static final Messages MSG = Messages.of(ChatPage.class);

    private volatile dev.bscode.api.tool.RunEdits edits;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC)
    void setEdits(dev.bscode.api.tool.RunEdits value) { edits = value; }
    void unsetEdits(dev.bscode.api.tool.RunEdits value) { if (edits == value) edits = null; }
    dev.bscode.api.tool.RunEdits edits() { return edits; }

    private final AtomicReference<AgentService> agent = new AtomicReference<>();
    private final AtomicReference<ConversationStore> store = new AtomicReference<>();
    private final AtomicReference<ProjectStore> projects = new AtomicReference<>();
    private final AtomicReference<GitService> git = new AtomicReference<>();
    /** Saves and loads, one at a time and in order: a load sees every save queued before it. */
    private ExecutorService storeWork;
    private final List<ModelProvider> providers = new CopyOnWriteArrayList<>();
    private volatile ChatView view;
    private final AtomicReference<Navigator> navigator = new AtomicReference<>();
    /** The Repository page's id (bscode-ui-repository, a plugin this one doesn't import). */
    static final String REPOSITORY_PAGE = "repository";

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAgent(AgentService service) {
        agent.set(service);
    }

    void unsetAgent(AgentService service) {
        agent.compareAndSet(service, null);
    }

    /** Optional: to open the Repository page from the git badge. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setNavigator(Navigator n) {
        navigator.set(n);
    }

    void unsetNavigator(Navigator n) {
        navigator.compareAndSet(n, null);
    }

    /** Whether the Repository page is there to show a folder's repository. */
    boolean canOpenRepository() {
        Navigator n = navigator.get();
        return n != null && n.has(REPOSITORY_PAGE);
    }

    /** Shows a folder's repository on the Repository page (when there is one). */
    void openRepository(Path folder) {
        Navigator n = navigator.get();
        if (n != null && folder != null) {
            n.open(REPOSITORY_PAGE, Map.of("folder", folder.toString()));
        }
    }

    /** Optional: without a store the chat works, but nothing is saved. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setStore(ConversationStore service) {
        store.set(service);
        storeChanged();
    }

    void unsetStore(ConversationStore service) {
        if (store.compareAndSet(service, null)) {
            storeChanged();
        }
    }

    /** Optional: without it a folder can still be opened, it just isn't listed later. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setProjects(ProjectStore service) {
        projects.set(service);
        projectsChanged();
    }

    void unsetProjects(ProjectStore service) {
        if (projects.compareAndSet(service, null)) {
            projectsChanged();
        }
    }

    private void projectsChanged() {
        ChatView v = view;
        if (v != null) {
            v.projectsChanged();
        }
    }

    /** Optional: without it the chat shows no branch. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setGit(GitService service) {
        git.set(service);
        gitChanged();
    }

    void unsetGit(GitService service) {
        if (git.compareAndSet(service, null)) {
            gitChanged();
        }
    }

    void openFiles(Path folder) {
        Navigator n = navigator.get();
        if (n != null) n.open("files", Map.of("folder", folder.toString()));
    }

    private void gitChanged() {
        ChatView v = view;
        if (v != null) {
            v.gitChanged();
        }
    }

    GitService git() {
        return git.get();
    }

    ProjectStore projects() {
        return projects.get();
    }

    private void storeChanged() {
        ChatView v = view;
        if (v != null) {
            v.storeChanged();
        }
    }

    @Activate
    void activate() {
        storeWork = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("bscode-chat-store").factory());
    }

    @Deactivate
    void deactivate() throws InterruptedException {
        storeWork.shutdown(); // queued saves still run
        if (!storeWork.awaitTermination(5, TimeUnit.SECONDS)) {
            storeWork.shutdownNow();
        }
    }

    ConversationStore store() {
        return store.get();
    }

    /** Runs storage work off the FX thread, after the work queued before it. */
    void background(Runnable work) {
        try {
            storeWork.execute(work);
        } catch (RejectedExecutionException e) {
            // stopping: the view is being disposed
        }
    }

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addProvider(ModelProvider provider) {
        providers.add(provider);
        providersChanged();
    }

    void removeProvider(ModelProvider provider) {
        providers.remove(provider);
        providersChanged();
    }

    private void providersChanged() {
        ChatView v = view;
        if (v != null) {
            v.refreshModels();
        }
    }

    AgentService agent() {
        return agent.get();
    }

    List<ModelProvider> providers() {
        return List.copyOf(providers);
    }

    // ---- UiContribution -----------------------------------------------------------------

    @Override
    public String id() {
        return "chat";
    }

    @Override
    public String title() {
        return MSG.get("chat.title");
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public Node createIcon() {
        return Icons.icon(Icons.CHAT, 18);
    }

    @Override
    public Node createView() {
        ChatView v = new ChatView(this);
        view = v;
        v.refreshModels();
        return v.root();
    }

    @Override
    public void disposeView() {
        ChatView v = view;
        view = null;
        if (v != null) {
            v.dispose();
        }
    }
}
