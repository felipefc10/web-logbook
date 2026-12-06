package models_test

import (
	"path/filepath"
	"testing"

	"github.com/google/uuid"
	"github.com/vsimakhin/web-logbook/internal/driver"
	"github.com/vsimakhin/web-logbook/internal/models"
)

func TestNewTypesGetSEOrMEPrefilled(t *testing.T) {
	db, err := driver.OpenDB("sqlite", filepath.Join(t.TempDir(), "web-logbook.sql"))
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	m := &models.DBModel{DB: db}

	add := func(model, reg string, se, me int) {
		t.Helper()
		var fr models.FlightRecord
		fr.UUID = uuid.NewString()
		fr.Date = "2026-12-06"
		fr.Aircraft.Model, fr.Aircraft.Reg = model, reg
		fr.Time.SE, fr.Time.ME, fr.Time.Total = se, me, se+me
		if err := m.InsertFlightRecord(fr); err != nil {
			t.Fatal(err)
		}
		if err := m.GenerateAircraftTable(); err != nil {
			t.Fatal(err)
		}
	}
	autoFill := func(model string) (se, me bool) {
		t.Helper()
		cats, err := m.GetAircraftModelsCategories()
		if err != nil {
			t.Fatal(err)
		}
		for _, c := range cats {
			if c.Model == model {
				return c.TimeFieldsAutoFill.SE, c.TimeFieldsAutoFill.ME
			}
		}
		t.Fatalf("%s not in the types", model)
		return
	}

	add("C172", "DERKS", 90, 0)
	add("P06T", "ECOBM", 0, 70)
	add("SIM", "", 0, 0)
	add("GLID", "DGLID", 0, 0)
	if se, me := autoFill("C172"); !se || me {
		t.Errorf("C172: se %v me %v, want SE only", se, me)
	}
	if se, me := autoFill("P06T"); se || !me {
		t.Errorf("P06T: se %v me %v, want ME only", se, me)
	}
	if se, me := autoFill("GLID"); se || me {
		t.Errorf("GLID (no SE or ME time): se %v me %v, want both off", se, me)
	}

	// The pilot's choice stays: the type is not prefilled again.
	var c models.Category
	c.Model = "C172"
	if err := m.UpdateAircraftModelsCategories(c); err != nil {
		t.Fatal(err)
	}
	add("C172", "DERKS", 60, 0)
	if se, me := autoFill("C172"); se || me {
		t.Errorf("C172 after the pilot switched it off: se %v me %v, want both off", se, me)
	}
}
