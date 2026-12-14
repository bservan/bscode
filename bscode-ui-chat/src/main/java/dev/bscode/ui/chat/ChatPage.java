package dev.bscode.ui.chat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import dev.bscode.i18n.Messages;
import dev.bscode.api.agent.AgentService;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.ui.kit.Icons;
import javafx.scene.Node;

/** The chat page. */
@Component(service = UiContribution.class)
public class ChatPage implements UiContribution {

    private static final Messages MSG = Messages.of(ChatPage.class);

    private final AtomicReference<AgentService> agent = new AtomicReference<>();
    private final List<ModelProvider> providers = new CopyOnWriteArrayList<>();
    private volatile ChatView view;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAgent(AgentService service) {
        agent.set(service);
    }

    void unsetAgent(AgentService service) {
        agent.compareAndSet(service, null);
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
