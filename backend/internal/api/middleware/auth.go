package middleware

import (
	"encoding/json"
	"net/http"
	"strings"

	"ubuntu-control-panel/backend/internal/api/handlers"
	"ubuntu-control-panel/backend/internal/auth"
	"ubuntu-control-panel/backend/internal/config"
)

func AuthMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// Allow unauthenticated endpoints
		path := r.URL.Path
		if path == "/api/v1/health" || path == "/api/v1/pair" {
			next.ServeHTTP(w, r)
			return
		}

		// Bearer authentication is header-only. Tokens in URLs are disallowed
		// because they may be persisted in logs and diagnostic artifacts.
		var token string
		authHeader := r.Header.Get("Authorization")
		if strings.HasPrefix(authHeader, "Bearer ") {
			token = strings.TrimPrefix(authHeader, "Bearer ")
		}

		if token == "" {
			writeUnauthorized(w, "Token Bearer tidak ditemukan.")
			return
		}

		cfg, err := config.LoadConfig()
		if err != nil || !auth.VerifyToken(token, cfg) {
			writeUnauthorized(w, "Token Bearer tidak valid atau telah dicabut.")
			return
		}

		next.ServeHTTP(w, r)
	})
}

func writeUnauthorized(w http.ResponseWriter, message string) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(http.StatusUnauthorized)
	resp := handlers.ApiResponse[any]{
		Success: false,
		Data:    nil,
		Error: &handlers.ApiError{
			Code:    "UNAUTHORIZED",
			Message: message,
		},
	}
	_ = json.NewEncoder(w).Encode(resp)
}
