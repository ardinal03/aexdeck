package handlers

import (
	"encoding/json"
	"net/http"
)

type ApiResponse[T any] struct {
	Success bool      `json:"success"`
	Data    *T        `json:"data,omitempty"`
	Error   *ApiError `json:"error,omitempty"`
}

type ApiError struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

func WriteSuccess[T any](w http.ResponseWriter, statusCode int, data T) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(statusCode)
	resp := ApiResponse[T]{
		Success: true,
		Data:    &data,
		Error:   nil,
	}
	_ = json.NewEncoder(w).Encode(resp)
}

func WriteError(w http.ResponseWriter, statusCode int, code string, message string) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(statusCode)
	resp := ApiResponse[any]{
		Success: false,
		Data:    nil,
		Error: &ApiError{
			Code:    code,
			Message: message,
		},
	}
	_ = json.NewEncoder(w).Encode(resp)
}
