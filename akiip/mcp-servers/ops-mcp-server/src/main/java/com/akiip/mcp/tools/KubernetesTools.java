package com.akiip.mcp.tools;

import com.akiip.commons.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * k8s.get_pods (read-only) and k8s.restart_deployment (write, destructive). SIMULATED: no cluster is touched; a
 * restart is only recorded and reported. Wire a real Kubernetes client here (with a service account limited to
 * "rollout restart" in the allowed namespaces) to make it real; the approval workflow in front of it stays the same.
 */
@Configuration(proxyBeanMethods = false)
class KubernetesTools {

    private static final Logger log = LoggerFactory.getLogger(KubernetesTools.class);
    private static final Map<String, Integer> RESTARTS = new ConcurrentHashMap<>();

    @Bean
    McpTool getPods() {
        return new McpTool() {
            public String name() { return "k8s.get_pods"; }
            public String title() { return "Pod status"; }
            public String description() { return "Lists the pods of an app in a namespace with status, restarts and age."; }
            public Map<String, Object> inputSchema() {
                return McpTool.schema(Map.of("namespace", McpTool.string("Namespace, e.g. payments"),
                        "app", McpTool.string("Value of the app label, e.g. upi-switch-adapter")), "namespace", "app");
            }
            public boolean readOnly() { return true; }
            public Result call(Map<String, Object> args, CurrentUser user) {
                String app = String.valueOf(args.get("app"));
                int restartedBy = RESTARTS.getOrDefault(args.get("namespace") + "/" + app, 0);
                List<Map<String, Object>> pods = List.of(
                        Map.of("name", app + "-7d9f8b-abcde", "status", "Running", "restarts", restartedBy, "ready", "1/1"),
                        Map.of("name", app + "-7d9f8b-fghij", "status", "Running", "restarts", restartedBy + 3, "ready", "1/1"),
                        Map.of("name", app + "-7d9f8b-klmno", "status", restartedBy > 0 ? "Running" : "CrashLoopBackOff",
                                "restarts", restartedBy + 7, "ready", restartedBy > 0 ? "1/1" : "0/1"));
                StringBuilder text = new StringBuilder();
                pods.forEach(p -> text.append(p.get("name")).append(' ').append(p.get("status")).append(" restarts=")
                        .append(p.get("restarts")).append('\n'));
                return Result.ok(text.toString().strip(), Map.of("pods", pods, "source", "simulated"));
            }
        };
    }

    @Bean
    McpTool restartDeployment() {
        return new McpTool() {
            public String name() { return "k8s.restart_deployment"; }
            public String title() { return "Restart a deployment (rolling)"; }
            public String description() { return "Rolling restart of a deployment, one pod at a time (kubectl rollout restart). Simulated."; }
            public Map<String, Object> inputSchema() {
                return McpTool.schema(Map.of("namespace", McpTool.string("Namespace, e.g. payments"),
                        "deployment", McpTool.string("Deployment name, e.g. upi-switch-adapter")), "namespace", "deployment");
            }
            public boolean readOnly() { return false; }
            public boolean destructive() { return true; }
            public Result call(Map<String, Object> args, CurrentUser user) {
                String key = args.get("namespace") + "/" + args.get("deployment");
                int count = RESTARTS.merge(key, 1, Integer::sum);
                log.warn("SIMULATED rollout restart of {} requested by {}", key, user.username());
                return Result.ok("deployment.apps/" + args.get("deployment") + " restarted (simulated, restart #" + count + ")",
                        Map.of("deployment", key, "restarted", true, "source", "simulated"));
            }
        };
    }
}
