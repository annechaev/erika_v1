"""HTTP-сервер поиска: POST /search -> HTML через CDP-браузер."""

from urllib.parse import quote_plus

import uvicorn
from fastapi import FastAPI
from pydantic import BaseModel

from browser_client import fetch_page

app = FastAPI()


class SearchRequest(BaseModel):
    query: str


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/search")
def search(request: SearchRequest):
    url = f"https://www.google.com/search?q={quote_plus(request.query)}"
    try:
        return {"query": request.query, "html": fetch_page(url, timeout_ms=20000)}
    except Exception as e:
        from fastapi.responses import JSONResponse
        return JSONResponse(status_code=502,
                            content={"error": f"Не удалось получить данные из браузера: {e}"})


if __name__ == "__main__":
    uvicorn.run(app, host="0.0.0.0", port=9002)
