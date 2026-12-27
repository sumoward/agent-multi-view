package ie.sumoward.agentmultiview.ui

internal class TerminalStartup<T> {
    class Request<T>(val workingDir: String, var allowAutoStart: Boolean) {
        val onReady = mutableListOf<(T) -> Unit>()
    }

    var pending: Request<T>? = null
        private set

    fun begin(workingDir: String, allowAutoStart: Boolean): Request<T> =
        Request<T>(workingDir, allowAutoStart).also { pending = it }

    fun finish(request: Request<T>): Boolean {
        if (pending !== request) return false
        cancel()
        return true
    }

    fun cancel() {
        pending = null
    }
}
