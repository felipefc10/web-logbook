package main

import (
	"encoding/json"
	"net/http"

	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
	"github.com/vsimakhin/web-logbook/internal/models"
)

func (app *application) HandlerApiCurrencytList(w http.ResponseWriter, r *http.Request) {
	currencies, err := app.db.GetCurrencies()
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, currencies)
}

func (app *application) HandlerApiCurrencyGet(w http.ResponseWriter, r *http.Request) {
	uuid := chi.URLParam(r, "uuid")
	currency, err := app.db.GetCurrency(uuid)
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, currency)
}

func (app *application) HandlerApiCurrencyNew(w http.ResponseWriter, r *http.Request) {
	var c models.Currency
	err := json.NewDecoder(r.Body).Decode(&c)
	if err != nil {
		app.handleError(w, err)
		return
	}

	uuid, err := uuid.NewRandom()
	if err != nil {
		app.handleError(w, err)
		return
	}
	c.UUID = uuid.String()

	err = app.db.InsertCurrency(c)
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, "New currency created")
}

func (app *application) HandlerApiCurrencyUpdate(w http.ResponseWriter, r *http.Request) {
	var c models.Currency
	err := json.NewDecoder(r.Body).Decode(&c)
	if err != nil {
		app.handleError(w, err)
		return
	}
	err = app.db.UpdateCurrency(c)
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, "Currency updated")
}

func (app *application) HandlerApiCurrencyDelete(w http.ResponseWriter, r *http.Request) {
	uuid := chi.URLParam(r, "uuid")
	err := app.db.DeleteCurrency(uuid)
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, "Currency deleted")
}

// HandlerApiCurrencyPresets lists the ready-made rules (fork addition); added says whether a rule
// with the same name is already in the logbook.
func (app *application) HandlerApiCurrencyPresets(w http.ResponseWriter, r *http.Request) {
	names, err := app.currencyNames()
	if err != nil {
		app.handleError(w, err)
		return
	}
	presets := make([]models.CurrencyPreset, len(models.EASACurrencyPresets))
	for i, p := range models.EASACurrencyPresets {
		p.Added = names[p.Rule.Name]
		presets[i] = p
	}
	app.writeJSON(w, http.StatusOK, presets)
}

// HandlerApiCurrencyPresetsAdd adds the chosen ready-made rules, skipping those already there.
func (app *application) HandlerApiCurrencyPresetsAdd(w http.ResponseWriter, r *http.Request) {
	var body struct {
		IDs []string `json:"ids"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		app.handleError(w, err)
		return
	}
	names, err := app.currencyNames()
	if err != nil {
		app.handleError(w, err)
		return
	}
	chosen := map[string]bool{}
	for _, id := range body.IDs {
		chosen[id] = true
	}
	added := 0
	for _, p := range models.EASACurrencyPresets {
		if !chosen[p.ID] || names[p.Rule.Name] {
			continue
		}
		c := p.Rule
		c.UUID = uuid.NewString()
		if err := app.db.InsertCurrency(c); err != nil {
			app.handleError(w, err)
			return
		}
		added++
	}
	app.writeJSON(w, http.StatusOK, map[string]int{"added": added})
}

func (app *application) currencyNames() (map[string]bool, error) {
	currencies, err := app.db.GetCurrencies()
	names := map[string]bool{}
	for _, c := range currencies {
		names[c.Name] = true
	}
	return names, err
}
