package macro

import (
	"testing"
)

func TestDefaultMacros(t *testing.T) {
	mm := NewMacroManager()
	macros := mm.ListMacros()

	if len(macros) == 0 {
		t.Fatalf("expected default macros to be non-empty")
	}

	foundChrome := false
	for _, m := range macros {
		if m.ID == "chrome" {
			foundChrome = true
			break
		}
	}

	if !foundChrome {
		t.Errorf("expected 'chrome' macro in default list")
	}
}

func TestExecuteMacroNotFound(t *testing.T) {
	mm := NewMacroManager()
	_, err := mm.ExecuteMacro("nonexistent_macro_id")
	if err != ErrMacroNotFound {
		t.Errorf("expected ErrMacroNotFound, got %v", err)
	}
}

func TestExecuteMacroEcho(t *testing.T) {
	mm := NewMacroManager()
	mm.mu.Lock()
	mm.macros = append(mm.macros, Macro{
		ID:          "test-echo",
		Name:        "Test Echo",
		Icon:        "🧪",
		Description: "Unit Test Macro",
		Command:     "echo 'hello world'",
	})
	mm.mu.Unlock()

	pid, err := mm.ExecuteMacro("test-echo")
	if err != nil {
		t.Fatalf("failed to execute macro: %v", err)
	}
	if pid <= 0 {
		t.Errorf("expected valid pid > 0, got %d", pid)
	}
}
