const state = {
  token: localStorage.getItem("token"),
  user: JSON.parse(localStorage.getItem("user") || "null"),
  projects: [],
  tasks: [],
  users: []
};

const $ = (selector) => document.querySelector(selector);
const $$ = (selector) => [...document.querySelectorAll(selector)];

const api = async (path, options = {}) => {
  const response = await fetch(`/api${path}`, {
    ...options,
    headers: {
      "Content-Type": "application/json",
      ...(state.token ? { Authorization: `Bearer ${state.token}` } : {}),
      ...(options.headers || {})
    }
  });
  const data = response.status === 204 ? {} : await response.json();
  if (!response.ok) {
    throw new Error(data.error || "Request failed");
  }
  return data;
};

const formData = (form) => Object.fromEntries(new FormData(form).entries());

const showMessage = (text) => {
  const message = $("#message");
  message.textContent = text;
  message.hidden = false;
  window.setTimeout(() => (message.hidden = true), 3200);
};

const login = async (email, password) => {
  const data = await api("/auth/login", {
    method: "POST",
    body: JSON.stringify({ email, password })
  });
  state.token = data.token;
  state.user = data.user;
  localStorage.setItem("token", state.token);
  localStorage.setItem("user", JSON.stringify(state.user));
  await loadApp();
};

const loadApp = async () => {
  if (!state.token) {
    $("#authView").hidden = false;
    $("#appView").hidden = true;
    $("#logoutButton").hidden = true;
    return;
  }

  $("#authView").hidden = true;
  $("#appView").hidden = false;
  $("#logoutButton").hidden = false;
  $("#profileCard").innerHTML = `<strong>${state.user.name}</strong><span>${state.user.email}</span>`;
  $("#rolePill").textContent = state.user.role;
  $$(".admin-only").forEach((node) => (node.hidden = state.user.role !== "ADMIN"));

  await refresh();
};

const refresh = async () => {
  const [dashboard, projects, tasks, users] = await Promise.all([
    api("/dashboard"),
    api("/projects"),
    api("/tasks"),
    api("/users")
  ]);

  state.projects = projects.projects;
  state.tasks = tasks.tasks;
  state.users = users.users;

  renderDashboard(dashboard);
  renderProjects();
  renderTasks();
  renderTeam();
  fillTaskFormOptions();
};

const renderDashboard = (dashboard) => {
  $("#metricTotal").textContent = dashboard.total;
  $("#metricTodo").textContent = dashboard.todo;
  $("#metricProgress").textContent = dashboard.inProgress;
  $("#metricDone").textContent = dashboard.done;
  $("#metricOverdue").textContent = dashboard.overdue;

  $("#recentTasks").innerHTML = state.tasks.slice(0, 4).map(taskCard).join("") || empty("No tasks yet");
  $("#projectSummary").innerHTML = state.projects.map(projectSummary).join("") || empty("No projects yet");
};

const renderProjects = () => {
  $("#projectsList").innerHTML = state.projects.map((project) => {
    const availableMembers = state.users
      .filter((user) => !project.memberIds.includes(user.id))
      .map((user) => `<option value="${user.id}">${escapeHtml(user.name)}</option>`)
      .join("");

    return `
      <article class="project-card">
        <h4>${escapeHtml(project.name)}</h4>
        <p>${escapeHtml(project.description || "No description")}</p>
        <div class="task-meta">
          <span class="tag blue">${project.taskCount} tasks</span>
          <span class="tag">${project.members.length} members</span>
        </div>
        <p>${project.members.map((user) => escapeHtml(user.name)).join(", ")}</p>
        ${state.user.role === "ADMIN" ? `
          <div class="member-row">
            <select data-member-select="${project.id}">${availableMembers || "<option value=''>All users added</option>"}</select>
            <button class="small-button" data-add-member="${project.id}">Add</button>
            <button class="small-button danger-button" data-delete-project="${project.id}">Delete</button>
          </div>
        ` : ""}
      </article>
    `;
  }).join("") || empty("No projects available");
};

const renderTasks = () => {
  $("#todoTasks").innerHTML = state.tasks.filter((task) => task.status === "TODO").map(taskCard).join("") || empty("No pending tasks");
  $("#progressTasks").innerHTML = state.tasks.filter((task) => task.status === "IN_PROGRESS").map(taskCard).join("") || empty("No active tasks");
  $("#doneTasks").innerHTML = state.tasks.filter((task) => task.status === "DONE").map(taskCard).join("") || empty("No completed tasks");
};

const renderTeam = () => {
  $("#teamList").innerHTML = state.users.map((user) => `
    <article class="team-card">
      <h4>${escapeHtml(user.name)}</h4>
      <p>${escapeHtml(user.email)}</p>
      <span class="tag ${user.role === "ADMIN" ? "blue" : ""}">${user.role}</span>
    </article>
  `).join("");
};

const fillTaskFormOptions = () => {
  const projectSelect = $("#taskForm select[name='projectId']");
  const userSelect = $("#taskForm select[name='assigneeId']");
  projectSelect.innerHTML = state.projects.map((project) => `<option value="${project.id}">${escapeHtml(project.name)}</option>`).join("");
  userSelect.innerHTML = state.users.map((user) => `<option value="${user.id}">${escapeHtml(user.name)} (${user.role})</option>`).join("");
  $("#taskForm input[name='dueDate']").value ||= new Date(Date.now() + 86400000).toISOString().slice(0, 10);
};

const projectSummary = (project) => `
  <article class="task-card">
    <h4>${escapeHtml(project.name)}</h4>
    <p>${escapeHtml(project.description || "No description")}</p>
    <div class="task-meta">
      <span class="tag blue">${project.taskCount} tasks</span>
      <span class="tag">${project.members.length} members</span>
    </div>
  </article>
`;

const taskCard = (task) => `
  <article class="task-card">
    <h4>${escapeHtml(task.title)}</h4>
    <p>${escapeHtml(task.description || "No description")}</p>
    <div class="task-meta">
      <span class="tag blue">${escapeHtml(task.projectName)}</span>
      <span class="tag">${escapeHtml(task.assigneeName)}</span>
      <span class="tag warning">${task.priority}</span>
      ${task.overdue ? "<span class='tag danger'>Overdue</span>" : ""}
    </div>
    <p>Due ${escapeHtml(task.dueDate)}</p>
    <div class="task-actions">
      ${["TODO", "IN_PROGRESS", "DONE"].map((status) => `
        <button class="${task.status === status ? "active" : ""}" data-status="${status}" data-task="${task.id}">
          ${status.replace("_", " ")}
        </button>
      `).join("")}
    </div>
  </article>
`;

const empty = (text) => `<div class="empty">${text}</div>`;

const escapeHtml = (value) => String(value ?? "")
  .replaceAll("&", "&amp;")
  .replaceAll("<", "&lt;")
  .replaceAll(">", "&gt;")
  .replaceAll('"', "&quot;")
  .replaceAll("'", "&#039;");

$("#loginForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  try {
    const data = formData(event.target);
    await login(data.email, data.password);
  } catch (error) {
    alert(error.message);
  }
});

$("#signupForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  try {
    const data = formData(event.target);
    const result = await api("/auth/signup", { method: "POST", body: JSON.stringify(data) });
    state.token = result.token;
    state.user = result.user;
    localStorage.setItem("token", state.token);
    localStorage.setItem("user", JSON.stringify(state.user));
    await loadApp();
  } catch (error) {
    alert(error.message);
  }
});

$$("[data-demo]").forEach((button) => {
  button.addEventListener("click", () => {
    const admin = button.dataset.demo === "admin";
    $("#loginForm input[name='email']").value = admin ? "admin@taskmanager.dev" : "member@taskmanager.dev";
    $("#loginForm input[name='password']").value = admin ? "admin123" : "member123";
  });
});

$("#logoutButton").addEventListener("click", () => {
  localStorage.removeItem("token");
  localStorage.removeItem("user");
  state.token = null;
  state.user = null;
  loadApp();
});

$$(".nav-button").forEach((button) => {
  button.addEventListener("click", () => {
    $$(".nav-button").forEach((item) => item.classList.remove("active"));
    button.classList.add("active");
    const view = button.dataset.view;
    $("#viewTitle").textContent = button.textContent;
    $$(".view").forEach((section) => (section.hidden = section.id !== `${view}View`));
  });
});

$("#projectForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  try {
    await api("/projects", { method: "POST", body: JSON.stringify(formData(event.target)) });
    event.target.reset();
    showMessage("Project created");
    await refresh();
  } catch (error) {
    showMessage(error.message);
  }
});

$("#taskForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  try {
    await api("/tasks", { method: "POST", body: JSON.stringify(formData(event.target)) });
    event.target.reset();
    showMessage("Task created");
    await refresh();
  } catch (error) {
    showMessage(error.message);
  }
});

document.addEventListener("click", async (event) => {
  const statusButton = event.target.closest("[data-status]");
  const addMemberButton = event.target.closest("[data-add-member]");
  const deleteProjectButton = event.target.closest("[data-delete-project]");

  try {
    if (statusButton) {
      await api(`/tasks/${statusButton.dataset.task}/status`, {
        method: "PATCH",
        body: JSON.stringify({ status: statusButton.dataset.status })
      });
      await refresh();
    }

    if (addMemberButton) {
      const projectId = addMemberButton.dataset.addMember;
      const userId = document.querySelector(`[data-member-select="${projectId}"]`).value;
      if (!userId) return;
      await api(`/projects/${projectId}/members`, {
        method: "POST",
        body: JSON.stringify({ userId })
      });
      await refresh();
    }

    if (deleteProjectButton && confirm("Delete this project and its tasks?")) {
      await api(`/projects/${deleteProjectButton.dataset.deleteProject}`, { method: "DELETE" });
      await refresh();
    }
  } catch (error) {
    showMessage(error.message);
  }
});

loadApp().catch((error) => {
  localStorage.clear();
  console.error(error);
  loadApp();
});
