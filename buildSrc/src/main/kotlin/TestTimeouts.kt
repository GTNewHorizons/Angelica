import org.gradle.api.tasks.testing.Test
import java.time.Duration

fun Test.limitRunTime() {
    systemProperty("junit.jupiter.execution.timeout.default", "60s")
    systemProperty("junit.jupiter.execution.timeout.threaddump.enabled", "true")
    timeout.set(Duration.ofMinutes(5))
}
