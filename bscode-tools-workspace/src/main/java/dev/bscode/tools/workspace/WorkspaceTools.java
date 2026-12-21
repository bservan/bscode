package dev.bscode.tools.workspace;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolContext;
import dev.bscode.api.tool.ToolPreview;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.diff.UnifiedDiff;
import dev.bscode.net.NetworkService;

/**
 * The tools of a run in a project folder; offered only there. Reading tools are read-only, file
 * changes are {@link RiskLevel#EDIT} (the "accept edits" mode runs them without asking), commands are
 * {@link RiskLevel#DANGEROUS} (always asked). Edits and writes show their diff before they are approved.
 */
@Component(service = ToolProvider.class, configurationPid = WorkspaceConfig.PID)
@Designate(ocd = WorkspaceConfig.class)
public class WorkspaceTools implements ToolProvider {

    private static final Logger LOG = System.getLogger(WorkspaceTools.class.getName());

    static final ToolSpec READ = new ToolSpec("read_file",
            "Reads a text file in the project. Lines come numbered (number, tab, text). Long files: read parts with"
                    + " offset (first line, 1-based) and limit (number of lines, at most 2000).",
            """
            {"type":"object","properties":{
              "path":{"type":"string","description":"Path relative to the project folder."},
              "offset":{"type":"integer","description":"First line to read, 1-based."},
              "limit":{"type":"integer","description":"How many lines to read."}
            },"required":["path"]}""",
            RiskLevel.READ_ONLY);
    static final ToolSpec LIST = new ToolSpec("list_files",
            "Lists the files in a folder of the project and its subfolders (in a git repository: the files git"
                    + " doesn't ignore). Optionally only those matching a glob, e.g. *.java or src/**/test_*.py.",
            """
            {"type":"object","properties":{
              "path":{"type":"string","description":"Folder relative to the project folder; default: the project folder."},
              "pattern":{"type":"string","description":"Glob pattern; without a slash it matches file names."}
            }}""",
            RiskLevel.READ_ONLY);
    static final ToolSpec SEARCH = new ToolSpec("search_files",
            "Searches the project's text files for a regular expression (Java syntax) and returns matching"
                    + " lines as path:line: text.",
            """
            {"type":"object","properties":{
              "pattern":{"type":"string","description":"Regular expression to find in each line."},
              "path":{"type":"string","description":"File or folder to search; default: the project folder."},
              "glob":{"type":"string","description":"Only files matching this glob, e.g. *.ts."},
              "ignore_case":{"type":"boolean"}
            },"required":["pattern"]}""",
            RiskLevel.READ_ONLY);
    static final ToolSpec EDIT = new ToolSpec("edit_file",
            "Changes a file by replacing old_string with new_string. old_string must match the file exactly"
                    + " (spaces and indentation too) and occur once, unless replace_all is true. Read the file first."
                    + " With an empty old_string, creates a new file containing new_string.",
            """
            {"type":"object","properties":{
              "path":{"type":"string","description":"Path relative to the project folder."},
              "old_string":{"type":"string","description":"The exact text to replace."},
              "new_string":{"type":"string","description":"The text to put in its place."},
              "replace_all":{"type":"boolean","description":"Replace every occurrence."}
            },"required":["path","old_string","new_string"]}""",
            RiskLevel.EDIT);
    static final ToolSpec WRITE = new ToolSpec("write_file",
            "Writes a whole file, creating it (and its folders) or replacing it. To change part of a file,"
                    + " prefer edit_file.",
            """
            {"type":"object","properties":{
              "path":{"type":"string","description":"Path relative to the project folder."},
              "content":{"type":"string","description":"The complete new content."}
            },"required":["path","content"]}""",
            RiskLevel.EDIT);
    static final ToolSpec RUN = new ToolSpec("run_command",
            "Runs a shell command in the project folder (bash or sh; cmd.exe on Windows) and returns its exit code"
                    + " and output. It gets no input, so it must not wait for any; it is stopped at the time limit."
                    + " Use it to build, test, run git and the like.",
            """
            {"type":"object","properties":{
              "command":{"type":"string","description":"The command line."},
              "timeout_seconds":{"type":"integer","description":"Time limit; default 120."}
            },"required":["command"]}""",
            RiskLevel.DANGEROUS);

    private final ObjectMapper json = new ObjectMapper();
    /** Static: Settings → Network restarts this with the new proxy variables. */
    @Reference
    NetworkService network;
    @Reference
    WorkspaceHistory history;
    private volatile WorkspaceConfig config;

    @Activate
    @Modified
    void activate(WorkspaceConfig config) {
        this.config = config;
    }

    @Override
    public String id() {
        return "workspace";
    }

    @Override
    public List<ToolSpec> tools() {
        return List.of(); // only in a project
    }

    @Override
    public List<ToolSpec> tools(ToolContext context) {
        if (context.workspaceFolder().isEmpty()) {
            return List.of();
        }
        List<ToolSpec> tools = new ArrayList<>(List.of(READ, LIST, SEARCH, EDIT, WRITE));
        if (config.commands()) {
            tools.add(RUN);
        }
        return tools;
    }

    @Override
    public ToolResult invoke(ToolCall call) {
        return ToolResult.error("These tools work only in a project.");
    }

    @Override
    public ToolResult invoke(ToolCall call, ToolContext context) throws Exception {
        Optional<Path> folder = context.workspaceFolder();
        if (folder.isEmpty()) {
            return invoke(call);
        }
        try {
            Workspace ws = new Workspace(folder.get());
            JsonNode args = json.readTree(call.arguments());
            return switch (call.name()) {
                case "read_file" -> ToolResult.ok(FileTools.read(ws, args));
                case "list_files" -> ToolResult.ok(FileTools.list(ws, args));
                case "search_files" -> ToolResult.ok(FileTools.search(ws, args));
                case "edit_file" -> ToolResult.ok(history.apply(context.runId(), ws, FileTools.planEdit(ws, args)));
                case "write_file" -> ToolResult.ok(history.apply(context.runId(), ws, FileTools.planWrite(ws, args)));
                case "run_command" -> runCommand(ws, args);
                default -> ToolResult.error("Unknown tool: " + call.name());
            };
        } catch (ToolFailure e) {
            return ToolResult.error(e.getMessage());
        } catch (com.fasterxml.jackson.core.JacksonException e) {
            return ToolResult.error("The arguments are not valid JSON: " + e.getOriginalMessage());
        } catch (IOException e) {
            return ToolResult.error(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private ToolResult runCommand(Workspace ws, JsonNode args) throws ToolFailure, IOException, InterruptedException {
        if (!config.commands()) {
            return ToolResult.error("Running commands is turned off in the settings.");
        }
        String command = FileTools.required(args, "command");
        int max = Math.max(1, config.maxCommandTimeoutSeconds());
        int seconds = args.path("timeout_seconds").asInt(config.commandTimeoutSeconds());
        seconds = Math.min(Math.max(1, seconds), max);
        CommandRunner.Result r = CommandRunner.run(command, ws.root(), Duration.ofSeconds(seconds),
                network.proxyEnvironment());
        String output = r.output().isBlank() ? "(no output)" : r.output();
        if (r.timedOut()) {
            return ToolResult.error("Stopped after " + seconds + " s (time limit).\n" + output);
        }
        String text = "Exit code: " + r.exitCode() + "\n" + output;
        return r.exitCode() == 0 ? ToolResult.ok(text) : ToolResult.error(text);
    }

    @Override
    public Optional<ToolPreview> preview(ToolCall call, ToolContext context) {
        Optional<Path> folder = context.workspaceFolder();
        if (folder.isEmpty()) {
            return Optional.empty();
        }
        try {
            Workspace ws = new Workspace(folder.get());
            JsonNode args = json.readTree(call.arguments());
            return switch (call.name()) {
                case "edit_file", "write_file" -> {
                    FileTools.Change change = call.name().equals("edit_file")
                            ? FileTools.planEdit(ws, args) : FileTools.planWrite(ws, args);
                    String verb = change.before() == null ? "Create " : "Change ";
                    yield Optional.of(new ToolPreview(verb + change.shown(), UnifiedDiff.format(change.diff()), null));
                }
                case "run_command" -> Optional.of(new ToolPreview("Run a command in " + ws.root().getFileName(),
                        null, FileTools.required(args, "command")));
                default -> Optional.empty();
            };
        } catch (ToolFailure e) {
            return Optional.of(ToolPreview.of(e.getMessage())); // it will fail: say why
        } catch (IOException e) {
            LOG.log(Level.DEBUG, "No preview for " + call.name(), e);
            return Optional.empty();
        }
    }
}
