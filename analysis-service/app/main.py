"""Socle FastAPI. Les modèles seront réalisés au chapitre 4 après validation."""

from fastapi import FastAPI

app = FastAPI(
    title="CardioView Analysis",
    version="0.1.0",
    description="Initialisation technique. Aucun modèle entraîné ou résultat disponible.",
)


@app.get("/health", tags=["technical"])
def health() -> dict[str, str | bool]:
    return {"status": "UP", "service": "analysis", "modelsReady": False}
