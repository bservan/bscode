package dev.bscode.requests;

import java.util.concurrent.atomic.AtomicReference;

import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import dev.bscode.api.ui.UiContribution;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.ui.kit.Fx;
import dev.bscode.ui.kit.Icons;
import javafx.scene.Node;

/**
 * The Requests page: sends HTTP(S) requests and opens WebSocket, Server-Sent Events, TCP, TLS and UDP
 * sessions. The network settings are taken dynamically, so a change in Settings → Network applies to the
 * next request without closing the page (and what is typed in it).
 */
@Component(service = UiContribution.class)
public final class RequestsPage implements UiContribution {
    private static final Messages MSG = Messages.of(RequestsPage.class);

    private final AtomicReference<NetworkService> network = new AtomicReference<>();
    private RequestsView view;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setNetwork(NetworkService service) {
        network.set(service);
    }

    void unsetNetwork(NetworkService service) {
        network.compareAndSet(service, null);
    }

    @Override
    public String id() {
        return "requests";
    }

    @Override
    public String title() {
        return MSG.get("requests.title");
    }

    @Override
    public int order() {
        return 60;
    }

    @Override
    public Node createIcon() {
        return Icons.icon(Icons.SEND, 18);
    }

    @Override
    public Node createView() {
        view = new RequestsView(network::get);
        return view.root();
    }

    @Override
    public void disposeView() {
        if (view != null) {
            view.dispose();
            view = null;
        }
    }

    @Deactivate
    void stop() {
        if (view != null) Fx.runAndWait(this::disposeView);
    }
}
