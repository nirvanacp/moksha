import computer.nirvana.moksha.javasdk.Session;
import java.util.concurrent.CompletionStage;

final class Settings {
    static CompletionStage<Boolean> available(Session session) {
        return session.verifyAccount("main");
    }
}
