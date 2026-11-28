package dk.aau.cs.verification;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.sun.jna.Platform;
import dk.aau.cs.debug.Logger;
import dk.aau.cs.util.MemoryMonitor;

public class ProcessRunner {

	private final String file;
	private final String arguments;
	private long runningTime = 0;
	private volatile Process process;
	private BufferedReader bufferedReaderStdout;
	private BufferedReader bufferedReaderStderr;

	private boolean error = false;

	public ProcessRunner(String file, String arguments, ModelChecker modelChecker) {
		// this.setName("verification thread");

		if (file == null || file.isEmpty()) {
			if (modelChecker == null) {
				throw new IllegalArgumentException("file");
			}

			modelChecker.setup(); // Ask user to setup engine
		}

		this.file = file;
		this.arguments = arguments;
	}

	public ProcessRunner(String file, String arguments) {
		this(file, arguments, null);
	}

	public long getRunningTime() {
		return runningTime;
	}

	public BufferedReader standardOutput() {
		return bufferedReaderStdout;
	}

	public BufferedReader errorOutput() {
		return bufferedReaderStderr;
	}

	public boolean error() {
		return error;
	}

	/** Stops the engine process and its children; one that ignores the request is killed forcibly after 2 seconds. */
	public void kill() {
		Process p = process;
		if (p != null) {
			p.descendants().forEach(ProcessHandle::destroy);
			p.destroy();
			CompletableFuture.delayedExecutor(2, TimeUnit.SECONDS).execute(() -> {
				p.descendants().forEach(ProcessHandle::destroyForcibly);
				if (p.isAlive()) p.destroyForcibly();
			});
		}
	}

	public void run() {
		long startTimeMs = 0, endTimeMs = 0;
		startTimeMs = System.currentTimeMillis();
		
		try {
			if (Platform.isWindows()) {
				Logger.log("Running: "+ "\"" + file + "\"" + " " + arguments);
			} else {
				Logger.log("Running: "+ file + " " + arguments);
			}

			process = EngineProcesses.register(Runtime.getRuntime().exec(getCmdArray()));
			MemoryMonitor.attach(process);
		} catch (IOException e1) {
			error = true;
			return;
		}

		//Wrapping in BufferDrain as windows has really small buffers.
		BufferDrain stdout = new BufferDrain(new BufferedReader(new InputStreamReader(process.getInputStream())));
		BufferDrain stderr = new BufferDrain(new BufferedReader(new InputStreamReader(process.getErrorStream())));

        stdout.start();
        stderr.start();

		try {
			process.waitFor();
		} catch (InterruptedException e) {
			// a cancelled verification: the engine must not keep running without anyone waiting for it
			kill();
			error = true;
			Thread.currentThread().interrupt(); // so a later engine run of the same cancelled verification stops too
			return;
		}
		endTimeMs = System.currentTimeMillis();

		try {
			stdout.join();
			stderr.join();
		} catch (InterruptedException e) {
			error = true;
			Thread.currentThread().interrupt();
			return;
		}

		bufferedReaderStdout = new BufferedReader(new StringReader(stdout.getString()));
		bufferedReaderStderr = new BufferedReader(new StringReader(stderr.getString()));

		runningTime = endTimeMs - startTimeMs;
	}
	
	// Return array containing executable path and arguments
	private String[] getCmdArray(){
		String[] argSplit = arguments.split("\\s+");		
		String[] cmdArray = new String[1 + argSplit.length];
		cmdArray[0] = file;
		System.arraycopy(argSplit, 0, cmdArray, 1, argSplit.length);
		
		return cmdArray;
	}
}
