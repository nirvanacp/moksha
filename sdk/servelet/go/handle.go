package servelet

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
)

// The request and reply documents of let_handle. Caller is the id of the applet that sent the
// request; the host sets it, and it is empty when no applet sent the request.
type hostRequest struct {
	Method string          `json:"method"`
	Path   string          `json:"path"`
	Body   json.RawMessage `json:"body"`
	Caller string          `json:"caller"`
}

// eraseMethod is the host's request to delete the caller's data. Applets cannot send it.
const eraseMethod = "ERASE"

type callerKey struct{}

// Caller returns the id of the applet that sent the request, such as "hn-bookmarks". The host
// sets it and an applet cannot choose it, so a servelet that several applets share can keep each
// applet's data to that applet. It is empty when no applet sent the request, as with the
// computer-side runner.
func Caller(r *http.Request) string {
	caller, _ := r.Context().Value(callerKey{}).(string)
	return caller
}

type hostResponse struct {
	Status int             `json:"status"`
	Body   json.RawMessage `json:"body"`
}

var (
	handler http.Handler
	eraser  func(caller string) error
)

// Serve registers the handler that answers every request. Call it once, from init.
func Serve(h http.Handler) {
	handler = h
}

// OnErase registers the function that deletes everything that belongs to one applet. The host
// calls it when the user clears that applet's data or removes it while another applet still
// uses this servelet. Without it the host keeps the applet's data. Call it once, from init.
func OnErase(fn func(caller string) error) {
	eraser = fn
}

func erase(caller string) []byte {
	switch {
	case eraser == nil:
		return failure(http.StatusNotImplemented, "NO_ERASER", "call servelet.OnErase from init")
	case caller == "":
		return failure(http.StatusBadRequest, "INVALID_REQUEST", "an erase needs a caller")
	}
	if err := eraser(caller); err != nil {
		return failure(http.StatusInternalServerError, "INTERNAL", err.Error())
	}
	reply, _ := json.Marshal(hostResponse{Status: http.StatusNoContent, Body: json.RawMessage("null")})
	return reply
}

func failure(status int, code, message string) []byte {
	body, _ := json.Marshal(map[string]any{"error": map[string]string{"code": code, "message": message}})
	reply, _ := json.Marshal(hostResponse{Status: status, Body: body})
	return reply
}

// dispatch turns one host request into an http.Request, runs the handler and returns the reply.
// A JSON response body is passed through; any other body becomes a JSON string.
func dispatch(raw []byte) (reply []byte) {
	defer releaseLeaked()
	defer func() {
		if r := recover(); r != nil {
			reply = failure(http.StatusInternalServerError, "INTERNAL", fmt.Sprint(r))
		}
	}()
	var request hostRequest
	if err := json.Unmarshal(raw, &request); err != nil || request.Method == "" || !strings.HasPrefix(request.Path, "/") {
		return failure(http.StatusBadRequest, "INVALID_REQUEST", "the host sent an invalid request")
	}
	if request.Method == eraseMethod {
		return erase(request.Caller)
	}
	if handler == nil {
		return failure(http.StatusServiceUnavailable, "NO_HANDLER", "call servelet.Serve from init")
	}
	var body io.Reader
	if len(request.Body) > 0 && !bytes.Equal(request.Body, []byte("null")) {
		body = bytes.NewReader(request.Body)
	}
	r, err := http.NewRequestWithContext(context.WithValue(context.Background(), callerKey{}, request.Caller), request.Method, request.Path, body)
	if err != nil {
		return failure(http.StatusBadRequest, "INVALID_REQUEST", "the method or path is not valid: "+err.Error())
	}
	r.RequestURI = request.Path
	r.Host = "servelet"
	r.RemoteAddr = "host"
	if body != nil {
		r.Header.Set("Content-Type", "application/json")
	}
	w := httptest.NewRecorder()
	handler.ServeHTTP(w, r)
	out := bytes.TrimSpace(w.Body.Bytes())
	switch {
	case len(out) == 0:
		out = []byte("null")
	case !json.Valid(out):
		out, _ = json.Marshal(string(out))
	}
	reply, _ = json.Marshal(hostResponse{Status: w.Code, Body: out})
	return reply
}
