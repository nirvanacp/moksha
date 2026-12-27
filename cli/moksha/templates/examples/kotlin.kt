import computer.nirvana.moksha.sdk.Session
import computer.nirvana.moksha.client.Codec
import computer.nirvana.moksha.runtime.Submission

suspend fun canOpenWebsiteSettings(session: Session): Boolean =
    session.verifyAccount("main")

// The caller retains the same key through cancellation or a lost reply.
// Use only on the scaffold's local demo control after a deliberate gesture.
suspend fun selectOnce(session: Session, key: Submission, empty: Codec<Unit>): String {
    require(key.context == "main" && key.command == "select" && key.target == "page")
    check(session.verifyAccount(key.context))
    val previous = session.lookup(key)
    if (previous != null) return previous.status
    check(key.beforeRevision == session.actionRevision(key.context, key.command, key.target))
    return session.perform(key, Unit, empty).await().status
}
