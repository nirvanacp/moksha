// Package servelet runs a Go HTTP handler as a Moksha servelet: a small backend that the host loads
// as a WebAssembly module and calls with one request at a time, with a SQLite database of its own.
//
// A servelet registers its handler in init and keeps main empty:
//
//	func init() {
//		if err := servelet.Migrate(schemaV1); err != nil {
//			panic(err)
//		}
//		mux := http.NewServeMux()
//		mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
//			servelet.JSON(w, http.StatusOK, map[string]bool{"ready": true})
//		})
//		servelet.Serve(mux)
//	}
//
//	func main() {}
//
// Build it with moksha servelet build. A build for the computer compiles, so go vet works, but every
// database or log call panics.
//
// A servelet has one database per servelet id, which the applets that bundle that id share. The
// first applet to use it becomes a member; another applet joins only with the module (by its
// SHA-256) a member runs now, and a member keeps its access through its own updates. An applet
// the host does not admit gets a database of its own. Applets that bundle the same build talk to
// one running instance. Caller(r) names the applet that sent a request; the host sets it and an
// applet cannot, so a shared servelet records which applet owns each piece of data and refuses
// or hides other applets' data. OnErase registers what deletes one applet's data when the user
// clears or removes that applet while another still uses the servelet.
//
// The driver binds a time.Time argument as RFC 3339 text in UTC and returns every text column as
// a string, so read such a column into a string and parse it with time.Parse(time.RFC3339Nano, s);
// scanning it into a *time.Time fails. Storing Unix milliseconds in an INTEGER column avoids both.
//
// The handler runs synchronously. Goroutines it starts pause when it returns, timers do not fire
// between requests, and the module cannot open files, sockets or network connections.
package servelet
