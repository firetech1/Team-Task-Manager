package com.suraj.taskmanager;

import com.suraj.taskmanager.http.ApiHandler;
import com.suraj.taskmanager.http.StaticFileHandler;
import com.suraj.taskmanager.store.DataStore;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.Executors;

public class App {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        DataStore store = new DataStore(Path.of("data", "team-task-manager.json"));
        store.load();

        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/api", new ApiHandler(store));
        server.createContext("/", new StaticFileHandler(Path.of("public")));
        server.setExecutor(Executors.newFixedThreadPool(12));
        server.start();

        System.out.println("Team Task Manager running at http://localhost:" + port);
    }
}
