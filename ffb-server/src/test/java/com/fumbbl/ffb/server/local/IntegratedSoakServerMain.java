package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.ServerMode;
import com.fumbbl.ffb.server.db.JdbcRequestConnections;
import com.fumbbl.ffb.server.match.IntegratedSoakMatchControl;
import com.fumbbl.ffb.server.match.SetupApplication;

import com.eclipsesource.json.JsonObject;
import org.eclipse.jetty.ee8.servlet.ServletContextHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;

/** Runs the regular local server with a control file in the dedicated soak container only. */
public final class IntegratedSoakServerMain extends LocalServerMain {
	private final Path controlDirectory;

	private IntegratedSoakServerMain(Path controlDirectory) { this.controlDirectory = controlDirectory; }

	public static void main(String[] args) throws Exception {
		if (args.length != 1) throw new IllegalArgumentException("Expected the isolated soak server properties file");
		var path = Path.of(System.getProperty("ffb.soak.control", "/soak-control"));
		if (!path.isAbsolute() || !Files.isDirectory(path) || !Files.isWritable(path))
			throw new IllegalArgumentException("The soak control directory must be absolute and writable");
		var properties = new Properties();
		try (var input = Files.newInputStream(Path.of(args[0]))) { properties.load(input); }
		validateProfile(properties);
		if (!ACCEPTANCE_DB_URL.equals(properties.getProperty("db.url"))
			|| properties.getProperty("local.browser.v2.proxy.profile") != null)
			throw new IllegalArgumentException("Soak control requires the dedicated loopback acceptance profile");
		System.setProperty("ffb.browser.timing", "true");
		System.setProperty("ffb.soak.timing", "true");
		new IntegratedSoakServerMain(path).startVerifiedProfile(properties);
	}

	@Override FantasyFootballServer createServer(Properties properties) {
		return new FantasyFootballServer(ServerMode.STANDALONE, properties) {
			@Override protected BrowserMatchServlet mountBrowser(ServletContextHandler context, JdbcRequestConnections connections) throws SQLException {
				var servlet = super.mountBrowser(context, connections);
				var transport = field(servlet, "transport", BrowserMatchTransport.class);
				var adapter = field(servlet, "adapter", BrowserV2Adapter.class);
				var setup = field(adapter, "setup", SetupApplication.class);
				var matches = new IntegratedSoakMatchControl(setup, connections, adapter::expireDecisions);
				context.addEventListener(new ServletContextListener() {
					private final ScheduledExecutorService control = Executors.newSingleThreadScheduledExecutor(work -> {
						var thread = new Thread(work, "integrated-soak-control");
						thread.setDaemon(true);
						return thread;
					});

					@Override public void contextInitialized(ServletContextEvent event) {
						try { publish("ready.json", matches.ready()); }
						catch (IOException | SQLException failure) { throw new IllegalStateException("Soak control preflight failed", failure); }
						control.scheduleWithFixedDelay(() -> poll(transport, matches), 50, 50, TimeUnit.MILLISECONDS);
					}

					@Override public void contextDestroyed(ServletContextEvent event) { control.shutdownNow(); }
				});
				return servlet;
			}
		};
	}

	private void poll(BrowserMatchTransport transport, IntegratedSoakMatchControl matches) {
		Path commandFile = controlDirectory.resolve("command.json");
		Path claimed = controlDirectory.resolve("command.active");
		try {
			Files.move(commandFile, claimed, StandardCopyOption.ATOMIC_MOVE);
		} catch (NoSuchFileException waiting) {
			return;
		} catch (IOException unavailable) {
			System.err.println("FFB_SOAK_CONTROL_ERROR command unavailable");
			return;
		}

		IntegratedSoakMatchControl.Command command = null;
		try (var input = Files.newInputStream(claimed, LinkOption.NOFOLLOW_LINKS)) {
			var body = input.readNBytes(1025);
			if (body.length > 1024) throw new IllegalArgumentException("Oversized soak control command");
			command = IntegratedSoakMatchControl.Command.parse(new String(body, StandardCharsets.UTF_8));
			publish("result.json", submit(transport, matches, command));
		} catch (Exception failed) {
			System.err.println("FFB_SOAK_CONTROL_ERROR " + failed.getClass().getSimpleName());
			try {
				publish("result.json", new JsonObject().add("code", command == null ? "INVALID_CONTROL" : "CONTROL_FAILED")
					.add("requestId", command == null ? "" : command.requestId()));
			} catch (IOException unavailable) {
				System.err.println("FFB_SOAK_CONTROL_ERROR result unavailable");
			}
			if (failed instanceof InterruptedException) Thread.currentThread().interrupt();
		} finally {
			try { Files.deleteIfExists(claimed); }
			catch (IOException unavailable) { System.err.println("FFB_SOAK_CONTROL_ERROR command cleanup failed"); }
		}
	}

	private JsonObject submit(BrowserMatchTransport transport, IntegratedSoakMatchControl matches,
		IntegratedSoakMatchControl.Command command) throws Exception {
		var result = new CompletableFuture<JsonObject>();
		var started = new CompletableFuture<Boolean>().completeOnTimeout(false, 3, TimeUnit.SECONDS);
		long expires = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
		transport.submitControl(() -> {
			if (System.nanoTime() >= expires) started.complete(false);
			if (!started.complete(true)) return;
			try { result.complete(matches.handle(command)); }
			catch (Exception failed) { result.completeExceptionally(failed); }
		}, () -> started.complete(false));
		if (!started.get()) throw new IllegalStateException("Soak control rejected or expired before starting");
		// Only queued work expires. Once the worker starts, publish its actual outcome.
		// The driver independently bounds the file request and records a timeout as unknown.
		return result.get();
	}

	private void publish(String name, JsonObject content) throws IOException {
		Path pending = Files.createTempFile(controlDirectory, ".result-", ".tmp");
		try {
			Files.writeString(pending, content.toString());
			Files.move(pending, controlDirectory.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(pending);
		}
	}

	private static <T> T field(Object object, String name, Class<T> type) {
		try {
			var field = object.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return type.cast(field.get(object));
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException("The test-only soak control could not attach to the V2 worker", failure);
		}
	}
}
