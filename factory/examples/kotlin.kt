import computer.nirvana.moksha.sdk.Session

suspend fun canOpenSettings(session: Session): Boolean =
    session.verifyAccount("main")
