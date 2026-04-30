package com.suraj.taskmanager.store;

import com.suraj.taskmanager.util.Json;
import com.suraj.taskmanager.util.Security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class DataStore {
    private final Path file;
    private final Map<String, Object> db = new LinkedHashMap<>();

    public DataStore(Path file) {
        this.file = file;
    }

    @SuppressWarnings("unchecked")
    public synchronized void load() throws IOException {
        if (Files.exists(file)) {
            Object parsed = Json.parse(Files.readString(file, StandardCharsets.UTF_8));
            if (parsed instanceof Map<?, ?> map) {
                db.clear();
                db.putAll((Map<String, Object>) map);
                ensureCollections();
                return;
            }
        }

        db.clear();
        db.put("users", new ArrayList<Map<String, Object>>());
        db.put("projects", new ArrayList<Map<String, Object>>());
        db.put("tasks", new ArrayList<Map<String, Object>>());
        db.put("sessions", new LinkedHashMap<String, String>());
        seed();
        save();
    }

    public synchronized Map<String, Object> signup(String name, String email, String password) {
        validateEmail(email);
        validatePassword(password);
        if (findUserByEmail(email) != null) {
            throw new IllegalArgumentException("Email is already registered");
        }

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", id());
        user.put("name", name);
        user.put("email", email.toLowerCase());
        user.put("role", users().isEmpty() ? "ADMIN" : "MEMBER");
        user.put("passwordHash", Security.sha256(password));
        users().add(user);
        saveQuietly();
        return login(email, password);
    }

    public synchronized Map<String, Object> login(String email, String password) {
        Map<String, Object> user = findUserByEmail(email);
        if (user == null || !Security.sha256(password).equals(user.get("passwordHash"))) {
            throw new IllegalArgumentException("Invalid email or password");
        }

        String token = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        sessions().put(token, user.get("id").toString());
        saveQuietly();
        return Map.of("token", token, "user", sanitizeUser(user));
    }

    public synchronized Map<String, Object> userByToken(String token) {
        String userId = sessions().get(token);
        if (userId == null) {
            return null;
        }
        return findById(users(), userId);
    }

    public synchronized List<Map<String, Object>> users() {
        return list("users");
    }

    public synchronized List<Map<String, Object>> projectsFor(Map<String, Object> user) {
        if (isAdmin(user)) {
            return withProjectStats(projects());
        }
        String userId = user.get("id").toString();
        return withProjectStats(projects().stream()
                .filter(project -> stringList(project, "memberIds").contains(userId))
                .toList());
    }

    public synchronized Map<String, Object> createProject(Map<String, Object> body, Map<String, Object> user) {
        String name = required(body, "name");
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", id());
        project.put("name", name);
        project.put("description", body.getOrDefault("description", ""));
        project.put("createdBy", user.get("id"));
        project.put("memberIds", new ArrayList<>(List.of(user.get("id").toString())));
        projects().add(project);
        saveQuietly();
        return withProjectStats(List.of(project)).getFirst();
    }

    public synchronized Map<String, Object> updateProject(String id, Map<String, Object> body) {
        Map<String, Object> project = require(projects(), id, "Project");
        project.put("name", required(body, "name"));
        project.put("description", body.getOrDefault("description", ""));
        saveQuietly();
        return withProjectStats(List.of(project)).getFirst();
    }

    public synchronized void deleteProject(String id) {
        require(projects(), id, "Project");
        projects().removeIf(project -> id.equals(project.get("id")));
        tasks().removeIf(task -> id.equals(task.get("projectId")));
        saveQuietly();
    }

    public synchronized Map<String, Object> addProjectMember(String projectId, String userId) {
        Map<String, Object> project = require(projects(), projectId, "Project");
        require(users(), userId, "User");
        List<String> memberIds = stringList(project, "memberIds");
        if (!memberIds.contains(userId)) {
            memberIds.add(userId);
            project.put("memberIds", memberIds);
        }
        saveQuietly();
        return withProjectStats(List.of(project)).getFirst();
    }

    public synchronized Map<String, Object> removeProjectMember(String projectId, String userId) {
        Map<String, Object> project = require(projects(), projectId, "Project");
        List<String> memberIds = stringList(project, "memberIds");
        memberIds.remove(userId);
        project.put("memberIds", memberIds);
        tasks().forEach(task -> {
            if (projectId.equals(task.get("projectId")) && userId.equals(task.get("assigneeId"))) {
                task.put("assigneeId", "");
            }
        });
        saveQuietly();
        return withProjectStats(List.of(project)).getFirst();
    }

    public synchronized List<Map<String, Object>> tasksFor(Map<String, Object> user) {
        List<Map<String, Object>> visible = isAdmin(user)
                ? tasks()
                : tasks().stream().filter(task -> user.get("id").equals(task.get("assigneeId"))).toList();
        return visible.stream().map(this::decorateTask).toList();
    }

    public synchronized Map<String, Object> createTask(Map<String, Object> body) {
        String projectId = required(body, "projectId");
        String assigneeId = required(body, "assigneeId");
        require(projects(), projectId, "Project");
        require(users(), assigneeId, "Assignee");

        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", id());
        task.put("title", required(body, "title"));
        task.put("description", body.getOrDefault("description", ""));
        task.put("projectId", projectId);
        task.put("assigneeId", assigneeId);
        task.put("status", normalizeStatus(body.getOrDefault("status", "TODO").toString()));
        task.put("priority", body.getOrDefault("priority", "MEDIUM"));
        task.put("dueDate", required(body, "dueDate"));
        tasks().add(task);
        saveQuietly();
        return decorateTask(task);
    }

    public synchronized Map<String, Object> updateTask(String id, Map<String, Object> body) {
        Map<String, Object> task = require(tasks(), id, "Task");
        String projectId = required(body, "projectId");
        String assigneeId = required(body, "assigneeId");
        require(projects(), projectId, "Project");
        require(users(), assigneeId, "Assignee");

        task.put("title", required(body, "title"));
        task.put("description", body.getOrDefault("description", ""));
        task.put("projectId", projectId);
        task.put("assigneeId", assigneeId);
        task.put("status", normalizeStatus(required(body, "status")));
        task.put("priority", body.getOrDefault("priority", "MEDIUM"));
        task.put("dueDate", required(body, "dueDate"));
        saveQuietly();
        return decorateTask(task);
    }

    public synchronized Map<String, Object> updateTaskStatus(String id, String status, Map<String, Object> user) {
        Map<String, Object> task = require(tasks(), id, "Task");
        if (!isAdmin(user) && !user.get("id").equals(task.get("assigneeId"))) {
            throw new SecurityException("Members can update only their assigned tasks");
        }
        task.put("status", normalizeStatus(status));
        saveQuietly();
        return decorateTask(task);
    }

    public synchronized void deleteTask(String id) {
        require(tasks(), id, "Task");
        tasks().removeIf(task -> id.equals(task.get("id")));
        saveQuietly();
    }

    public synchronized Map<String, Object> dashboard(Map<String, Object> user) {
        List<Map<String, Object>> visible = tasksFor(user);
        long total = visible.size();
        long todo = visible.stream().filter(task -> "TODO".equals(task.get("status"))).count();
        long progress = visible.stream().filter(task -> "IN_PROGRESS".equals(task.get("status"))).count();
        long done = visible.stream().filter(task -> "DONE".equals(task.get("status"))).count();
        long overdue = visible.stream().filter(task -> Boolean.TRUE.equals(task.get("overdue"))).count();

        return Map.of(
                "total", total,
                "todo", todo,
                "inProgress", progress,
                "done", done,
                "overdue", overdue
        );
    }

    private void seed() {
        Map<String, Object> admin = user("u-admin", "Suraj Gupta", "admin@taskmanager.dev", "ADMIN", "admin123");
        Map<String, Object> member = user("u-member", "Demo Member", "member@taskmanager.dev", "MEMBER", "member123");
        users().add(admin);
        users().add(member);

        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", "p-java");
        project.put("name", "Java Full Stack Assessment");
        project.put("description", "Team task manager built for the assignment using Java REST APIs and a responsive frontend.");
        project.put("createdBy", "u-admin");
        project.put("memberIds", new ArrayList<>(List.of("u-admin", "u-member")));
        projects().add(project);

        tasks().add(task("t-api", "Build REST API", "Authentication, projects, users, and tasks endpoints.", "p-java", "u-admin", "DONE", "HIGH", LocalDate.now().plusDays(1).toString()));
        tasks().add(task("t-ui", "Create dashboard UI", "Responsive dashboard for project and task tracking.", "p-java", "u-member", "IN_PROGRESS", "HIGH", LocalDate.now().plusDays(2).toString()));
        tasks().add(task("t-deploy", "Deploy on Railway", "Connect GitHub repository and publish the app.", "p-java", "u-admin", "TODO", "MEDIUM", LocalDate.now().minusDays(1).toString()));
    }

    private Map<String, Object> user(String id, String name, String email, String role, String password) {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", id);
        user.put("name", name);
        user.put("email", email);
        user.put("role", role);
        user.put("passwordHash", Security.sha256(password));
        return user;
    }

    private Map<String, Object> task(String id, String title, String description, String projectId, String assigneeId, String status, String priority, String dueDate) {
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", id);
        task.put("title", title);
        task.put("description", description);
        task.put("projectId", projectId);
        task.put("assigneeId", assigneeId);
        task.put("status", status);
        task.put("priority", priority);
        task.put("dueDate", dueDate);
        return task;
    }

    private Map<String, Object> decorateTask(Map<String, Object> task) {
        Map<String, Object> copy = new LinkedHashMap<>(task);
        Map<String, Object> project = findById(projects(), value(task, "projectId"));
        Map<String, Object> assignee = findById(users(), value(task, "assigneeId"));
        copy.put("projectName", project == null ? "Unassigned project" : project.get("name"));
        copy.put("assigneeName", assignee == null ? "Unassigned" : assignee.get("name"));
        copy.put("overdue", isOverdue(value(task, "dueDate"), value(task, "status")));
        return copy;
    }

    private List<Map<String, Object>> withProjectStats(List<Map<String, Object>> source) {
        return source.stream().map(project -> {
            Map<String, Object> copy = new LinkedHashMap<>(project);
            String projectId = value(project, "id");
            copy.put("members", stringList(project, "memberIds").stream()
                    .map(userId -> findById(users(), userId))
                    .filter(user -> user != null)
                    .map(this::sanitizeUser)
                    .toList());
            copy.put("taskCount", tasks().stream().filter(task -> projectId.equals(task.get("projectId"))).count());
            return copy;
        }).toList();
    }

    private boolean isOverdue(String dueDate, String status) {
        if ("DONE".equals(status) || dueDate.isBlank()) {
            return false;
        }
        return LocalDate.parse(dueDate).isBefore(LocalDate.now());
    }

    private void ensureCollections() {
        db.putIfAbsent("users", new ArrayList<Map<String, Object>>());
        db.putIfAbsent("projects", new ArrayList<Map<String, Object>>());
        db.putIfAbsent("tasks", new ArrayList<Map<String, Object>>());
        db.putIfAbsent("sessions", new LinkedHashMap<String, String>());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(String key) {
        return (List<Map<String, Object>>) db.get(key);
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> sessions() {
        return (Map<String, String>) db.get("sessions");
    }

    private List<Map<String, Object>> projects() {
        return list("projects");
    }

    private List<Map<String, Object>> tasks() {
        return list("tasks");
    }

    private Map<String, Object> require(List<Map<String, Object>> list, String id, String label) {
        Map<String, Object> item = findById(list, id);
        if (item == null) {
            throw new IllegalArgumentException(label + " not found");
        }
        return item;
    }

    private Map<String, Object> findUserByEmail(String email) {
        return users().stream()
                .filter(user -> email != null && email.equalsIgnoreCase(value(user, "email")))
                .findFirst()
                .orElse(null);
    }

    private Map<String, Object> findById(List<Map<String, Object>> list, String id) {
        return list.stream()
                .filter(item -> id != null && id.equals(item.get("id")))
                .findFirst()
                .orElse(null);
    }

    private Map<String, Object> sanitizeUser(Map<String, Object> user) {
        Map<String, Object> copy = new LinkedHashMap<>(user);
        copy.remove("passwordHash");
        return copy;
    }

    private boolean isAdmin(Map<String, Object> user) {
        return "ADMIN".equals(user.get("role"));
    }

    @SuppressWarnings("unchecked")
    private List<String> stringList(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value instanceof List<?> list) {
            return new ArrayList<>(list.stream().map(Object::toString).toList());
        }
        return new ArrayList<>();
    }

    private String required(Map<String, Object> body, String key) {
        String value = value(body, key);
        if (value.isBlank()) {
            throw new IllegalArgumentException(key + " is required");
        }
        return value;
    }

    private String normalizeStatus(String status) {
        String normalized = status.trim().toUpperCase();
        if (normalized.equals("TODO") || normalized.equals("IN_PROGRESS") || normalized.equals("DONE")) {
            return normalized;
        }
        throw new IllegalArgumentException("Status must be TODO, IN_PROGRESS, or DONE");
    }

    private void validateEmail(String email) {
        if (email == null || !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new IllegalArgumentException("Valid email is required");
        }
    }

    private void validatePassword(String password) {
        if (password == null || password.length() < 6) {
            throw new IllegalArgumentException("Password must be at least 6 characters");
        }
    }

    private String value(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value == null ? "" : value.toString();
    }

    private String id() {
        return UUID.randomUUID().toString();
    }

    private void saveQuietly() {
        try {
            save();
        } catch (IOException e) {
            throw new IllegalStateException("Could not save database", e);
        }
    }

    private void save() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, Json.stringify(db), StandardCharsets.UTF_8);
    }
}
