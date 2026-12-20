# Minas y Comodines — Buscaminas roguelike

Buscaminas con estructura de roguelike de cartas: 8 rondas × 3 tableros (pequeño,
grande, jefe). Cada clic puntúa **Fichas × Mult**; hay que llegar al objetivo
con clics limitados. Entre tableros se compran comodines y herramientas.

## Ejecutar

Abrir `index.html` en el navegador (no requiere build ni servidor).

## Estructura

```
index.html      # layout + estilos
js/engine.js    # lógica pura (tablero, puntuación, comodines, jefes, tienda). Sin DOM, usable en Node
js/game.js      # render, input (clic / clic derecho / mantener), sonido, guardado en localStorage
```

## Balance (en `js/engine.js`)

- `TARGET_BASE`: objetivo por ronda (×1 / ×1.5 / ×2 según tablero).
- `boardSpec()`: tamaño (9×9 → 16×16) y densidad de minas.
- `BASE_CLICKS`, `MAX_JOKERS`, `MAX_TOOLS`.
- Puntuación: 0 = 1 Ficha, número n = n×3 Fichas; Mult = 1 + ⌊casillas/10⌋.
- Comodines: array `JOKERS` con hooks `score`, `win`, `gen`, `mine`, `clicks`.

## Empaquetar

- Android: Capacitor (`npx cap init` apuntando a esta carpeta como `webDir`).
- Escritorio: Electron / Tauri cargando `index.html`.
