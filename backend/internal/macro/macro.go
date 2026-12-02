package macro

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sync"
	"ubuntu-control-panel/backend/internal/config"
)

type Macro struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Icon        string `json:"icon"`
	Description string `json:"description"`
	Category    string `json:"category,omitempty"`
	Command     string `json:"command,omitempty"`
}

var ErrMacroNotFound = errors.New("MACRO_NOT_FOUND")

type MacroManager struct {
	mu     sync.RWMutex
	macros []Macro
}

func DefaultMacros() []Macro {
	return []Macro{
		{ID: "chrome", Name: "Google Chrome", Icon: "🌐", Description: "Web Browser", Category: "Apps", Command: "google-chrome || google-chrome-stable"},
		{ID: "terminal", Name: "GNOME Terminal", Icon: "💻", Description: "Command Line Terminal", Category: "Apps", Command: "ptyxis || gnome-terminal || x-terminal-emulator"},
		{ID: "files", Name: "Files (Nautilus)", Icon: "📁", Description: "File Manager", Category: "Apps", Command: "nautilus"},
		{ID: "system-monitor", Name: "System Monitor", Icon: "📊", Description: "Task & Resource Manager", Category: "Apps", Command: "gnome-system-monitor"},
	}
}

func NewMacroManager() *MacroManager {
	mm := &MacroManager{}
	_ = mm.LoadMacros()
	return mm
}

func getMacrosFilePath() (string, error) {
	cfgDir, err := config.GetConfigDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(cfgDir, "macros.json"), nil
}

func (m *MacroManager) LoadMacros() error {
	m.mu.Lock()
	defer m.mu.Unlock()

	filePath, err := getMacrosFilePath()
	if err != nil {
		m.macros = DefaultMacros()
		return nil
	}

	data, err := os.ReadFile(filePath)
	if err != nil {
		if os.IsNotExist(err) {
			m.macros = DefaultMacros()
			_ = m.saveUnlocked()
			return nil
		}
		m.macros = DefaultMacros()
		return err
	}

	var customMacros []Macro
	if err := json.Unmarshal(data, &customMacros); err != nil || len(customMacros) == 0 {
		m.macros = DefaultMacros()
		return nil
	}

	m.macros = customMacros
	return nil
}

func (m *MacroManager) saveUnlocked() error {
	filePath, err := getMacrosFilePath()
	if err != nil {
		return err
	}
	_ = os.MkdirAll(filepath.Dir(filePath), 0755)
	data, err := json.MarshalIndent(m.macros, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(filePath, data, 0644)
}

func (m *MacroManager) ListMacros() []Macro {
	m.mu.RLock()
	defer m.mu.RUnlock()

	result := make([]Macro, len(m.macros))
	copy(result, m.macros)
	return result
}

func (m *MacroManager) ExecuteMacro(id string) (int, error) {
	m.mu.RLock()
	var target *Macro
	for _, mac := range m.macros {
		if mac.ID == id {
			target = &mac
			break
		}
	}
	m.mu.RUnlock()

	if target == nil {
		return 0, ErrMacroNotFound
	}

	cmdStr := target.Command
	if cmdStr == "" {
		return 0, fmt.Errorf("macro '%s' has empty command", id)
	}

	cmd := exec.Command("sh", "-c", cmdStr)
	if err := cmd.Start(); err != nil {
		return 0, fmt.Errorf("failed to execute macro '%s': %w", id, err)
	}

	pid := 0
	if cmd.Process != nil {
		pid = cmd.Process.Pid
	}
	return pid, nil
}
