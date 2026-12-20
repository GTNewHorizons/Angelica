package net.coderbot.iris.gl.shader;

import lombok.Getter;

@Getter
public class ShaderCompileException extends RuntimeException {
	private final String file;
	private final String log;

	public ShaderCompileException(String file, String log) {
		super(file + ": " + log);
		this.file = file;
		this.log = log;
	}

	public ShaderCompileException(String file, Throwable cause) {
		super("Could not build shader program " + file, cause);
		this.file = file;
		this.log = "";
	}
}
