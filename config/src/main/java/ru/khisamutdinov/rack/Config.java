package ru.khisamutdinov.rack;

import java.nio.file.*;
import org.eclipse.jgit.api.Git;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.config.server.EnableConfigServer;

@EnableConfigServer
@SpringBootApplication
public class Config {
    public static void main(String[] args) throws Exception {
        // Создаём локальный Git-репозиторий из поставляемой конфигурации.
        Path repo = Files.createTempDirectory("rack-config");
        try (Git git = Git.init().setInitialBranch("main").setDirectory(repo.toFile()).call();
             var files = Files.list(Path.of("/settings"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".properties")).toList()) {
                Files.copy(file, repo.resolve(file.getFileName()));
            }
            git.add().addFilepattern(".").call();
            var commit = git.commit().setMessage("Dispatch settings")
                    .setAuthor("Dispatch", "config@localhost").setCommitter("Dispatch", "config@localhost").call();
            System.out.println("Git config revision " + commit.getName());
        }
        System.setProperty("spring.cloud.config.server.git.uri", repo.toUri().toString());
        SpringApplication.run(Config.class, args);
    }
}
