package com.suraj.taskmanager.http;

import com.suraj.taskmanager.store.DataStore;
import com.suraj.taskmanager.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ApiHandler implements HttpHandler {
    private final DataStore store;

    public ApiHandler(DataStore store) {
        this.store = store;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            addCors(exchange);
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                send(exchange, 204, "");
                return;
            }

            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath().replaceFirst("^/api", "");
            List<String> parts = pathParts(path);

            if (parts.size() == 2 && parts.get(0).equals("auth") && parts.get(1).equals("signup") && method.equals("POST")) {
                signup(exchange);
                return;
            }
            if (parts.size() == 2 && parts.get(0).equals("auth") && parts.get(1).equals("login") && method.equals("POST")) {
                login(exchange);
                return;
            }

            Map<String, Object> user = requireUser(exchange);
            if (user == null) {
                return;
            }

            if (parts.size() == 1 && parts.get(0).equals("me") && method.equals("GET")) {
                ok(exchange, Map.of("user", sanitizeUser(user)));
                return;
            }
            if (parts.size() == 1 && parts.get(0).equals("dashboard") && method.equals("GET")) {
                ok(exchange, store.dashboard(user));
                return;
            }
            if (parts.size() == 1 && parts.get(0).equals("users") && method.equals("GET")) {
                ok(exchange, Map.of("users", store.users().stream().map(this::sanitizeUser).toList()));
                return;
            }
            if (parts.size() >= 1 && parts.get(0).equals("projects")) {
                handleProjects(exchange, method, parts, user);
                return;
            }
            if (parts.size() >= 1 && parts.get(0).equals("tasks")) {
                handleTasks(exchange, method, parts, user);
                return;
            }

            error(exchange, 404, "Endpoint not found");
        } catch (IllegalArgumentException ex) {
            error(exchange, 400, ex.getMessage());
        } catch (SecurityException ex) {
            error(exchange, 403, ex.getMessage());
        } catch (Exception ex) {
            ex.printStackTrace();
            error(exchange, 500, "Server error");
        }
    }

    private void signup(HttpExchange exchange) throws IOException {
        Map<String, Object> body = body(exchange);
        Map<String, Object> result = store.signup(
                text(body, "name"),
                text(body, "email"),
                text(body, "password")
        );
        ok(exchange, result);
    }

    private void login(HttpExchange exchange) throws IOException {
        Map<String, Object> body = body(exchange);
        Map<String, Object> result = store.login(text(body, "email"), text(body, "password"));
        ok(exchange, result);
    }

    private void handleProjects(HttpExchange exchange, String method, List<String> parts, Map<String, Object> user) throws IOException {
        if (parts.size() == 1 && method.equals("GET")) {
            ok(exchange, Map.of("projects", store.projectsFor(user)));
            return;
        }
        if (parts.size() == 1 && method.equals("POST")) {
            requireAdmin(user);
            ok(exchange, Map.of("project", store.createProject(body(exchange), user)));
            return;
        }
        if (parts.size() == 2 && method.equals("PUT")) {
            requireAdmin(user);
            ok(exchange, Map.of("project", store.updateProject(parts.get(1), body(exchange))));
            return;
        }
        if (parts.size() == 2 && method.equals("DELETE")) {
            requireAdmin(user);
            store.deleteProject(parts.get(1));
            ok(exchange, Map.of("message", "Project deleted"));
            return;
        }
        if (parts.size() == 3 && parts.get(2).equals("members") && method.equals("POST")) {
            requireAdmin(user);
            ok(exchange, Map.of("project", store.addProjectMember(parts.get(1), text(body(exchange), "userId"))));
            return;
        }
        if (parts.size() == 4 && parts.get(2).equals("members") && method.equals("DELETE")) {
            requireAdmin(user);
            ok(exchange, Map.of("project", store.removeProjectMember(parts.get(1), parts.get(3))));
            return;
        }
        error(exchange, 404, "Project endpoint not found");
    }

    private void handleTasks(HttpExchange exchange, String method, List<String> parts, Map<String, Object> user) throws IOException {
        if (parts.size() == 1 && method.equals("GET")) {
            ok(exchange, Map.of("tasks", store.tasksFor(user)));
            return;
        }
        if (parts.size() == 1 && method.equals("POST")) {
            requireAdmin(user);
            ok(exchange, Map.of("task", store.createTask(body(exchange))));
            return;
        }
        if (parts.size() == 2 && method.equals("PUT")) {
            requireAdmin(user);
            ok(exchange, Map.of("task", store.updateTask(parts.get(1), body(exchange))));
            return;
        }
        if (parts.size() == 2 && method.equals("DELETE")) {
            requireAdmin(user);
            store.deleteTask(parts.get(1));
            ok(exchange, Map.of("message", "Task deleted"));
            return;
        }
        if (parts.size() == 3 && parts.get(2).equals("status") && method.equals("PATCH")) {
            ok(exchange, Map.of("task", store.updateTaskStatus(parts.get(1), text(body(exchange), "status"), user)));
            return;
        }
        error(exchange, 404, "Task endpoint not found");
    }

    private Map<String, Object> requireUser(HttpExchange exchange) throws IOException {
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            error(exchange, 401, "Authorization token required");
            return null;
        }
        Map<String, Object> user = store.userByToken(header.substring("Bearer ".length()));
        if (user == null) {
            error(exchange, 401, "Invalid or expired token");
            return null;
        }
        return user;
    }

    private void requireAdmin(Map<String, Object> user) {
        if (!"ADMIN".equals(user.get("role"))) {
            throw new SecurityException("Admin role required");
        }
    }

    private Map<String, Object> sanitizeUser(Map<String, Object> user) {
        Map<String, Object> copy = new HashMap<>(user);
        copy.remove("passwordHash");
        return copy;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> body(HttpExchange exchange) throws IOException {
        String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (raw.isBlank()) {
            return new HashMap<>();
        }
        Object parsed = Json.parse(raw);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("JSON object expected");
        }
        return (Map<String, Object>) map;
    }

    private String text(Map<String, Object> body, String key) {
        Object value = body.get(key);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException(key + " is required");
        }
        return value.toString().trim();
    }

    private List<String> pathParts(String path) {
        return java.util.Arrays.stream(path.split("/"))
                .filter(part -> !part.isBlank())
                .toList();
    }

    private void ok(HttpExchange exchange, Object data) throws IOException {
        sendJson(exchange, 200, data);
    }

    private void error(HttpExchange exchange, int status, String message) throws IOException {
        sendJson(exchange, status, Map.of("error", message));
    }

    private void sendJson(HttpExchange exchange, int status, Object data) throws IOException {
        send(exchange, status, Json.stringify(data));
    }

    private void send(HttpExchange exchange, int status, String response) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void addCors(HttpExchange exchange) {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS");
    }
}
