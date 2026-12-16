package dev.bscode.ui.chat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import org.osgi.service.component.annotations.Component;

import dev.bscode.i18n.Messages;
import dev.bscode.api.agent.ApprovalHandler;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.ui.kit.Dialogs;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Ui;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Asks the user before the agent runs a tool that is not read-only.
 * A component of its own: {@link ChatPage} uses the agent service, which uses this handler,
 * so keeping them apart avoids a reference cycle.
 */
@Component(service = ApprovalHandler.class)
public class ApprovalDialog implements ApprovalHandler {

    private static final Messages MSG = Messages.of(ApprovalDialog.class);

    @Override
    public CompletionStage<Boolean> approve(ToolCall call, ToolSpec spec) {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Platform.runLater(() -> {
            ButtonType allow = new ButtonType(MSG.get("approval.allow"), ButtonBar.ButtonData.OK_DONE);
            ButtonType deny = new ButtonType(MSG.get("approval.deny"), ButtonBar.ButtonData.CANCEL_CLOSE);
            Alert alert = Dialogs.own(new Alert(Alert.AlertType.NONE, "", allow, deny), null);
            alert.setTitle(MSG.get("approval.title"));
            alert.setHeaderText(MSG.get("approval.header", spec.name()));

            HBox risk = new HBox(8, Icons.icon(Icons.WARNING, 16),
                    Ui.badge(riskLabel(spec.risk()), Ui.Tone.WARNING));
            risk.setAlignment(Pos.CENTER_LEFT);
            TextArea args = new TextArea(call.arguments());
            args.setEditable(false);
            args.setWrapText(true);
            args.setPrefRowCount(6);
            args.getStyleClass().add(Styles.MONO);
            VBox content = new VBox(10, Ui.text(spec.description()), risk, Ui.caption(MSG.get("approval.arguments")), args);
            content.setPrefWidth(460);
            alert.getDialogPane().setContent(content);
            Dialogs.style(alert, allow, Styles.PRIMARY);
            answer.complete(alert.showAndWait().filter(allow::equals).isPresent());
        });
        return answer;
    }

    private static String riskLabel(RiskLevel risk) {
        return switch (risk) {
            case READ_ONLY -> MSG.get("risk.read.only");
            case EDIT -> MSG.get("risk.edit");
            case WRITE -> MSG.get("risk.write");
            case DANGEROUS -> MSG.get("risk.dangerous");
        };
    }
}
