-- Migración V8: Soporte para grabación en segmentos y registro de tramos sin video
ALTER TABLE grabaciones
    ADD COLUMN cantidad_segmentos INTEGER DEFAULT 0,
    ADD COLUMN ruta_directorio VARCHAR(500),
    ADD COLUMN tramos_sin_video TEXT,
    ADD COLUMN escribiendo_video BOOLEAN NOT NULL DEFAULT FALSE;
