CREATE TABLE IF NOT EXISTS projects (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    source_epub_path TEXT NOT NULL,
    title TEXT,
    author TEXT,
    source_language TEXT,
    target_language TEXT NOT NULL,
    opf_path TEXT NOT NULL,
    model TEXT NOT NULL,
    model_is_free INTEGER NOT NULL,
    glossary_path TEXT,
    translate_alt INTEGER NOT NULL DEFAULT 1,
    skip_front_matter INTEGER NOT NULL DEFAULT 1,
    front_matter_until TEXT,
    status TEXT NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS documents (
     id INTEGER PRIMARY KEY AUTOINCREMENT,
     spine_index INTEGER NOT NULL,
     manifest_id TEXT NOT NULL,
     href TEXT NOT NULL,
     relative_path TEXT NOT NULL,
     media_type TEXT NOT NULL,
     properties TEXT NOT NULL,
     linear INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS paragraphs (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      document_id INTEGER NOT NULL REFERENCES documents(id),
      document_index INTEGER NOT NULL,
      xpath TEXT NOT NULL,
      tag TEXT NOT NULL,
      source_text TEXT NOT NULL,
      source_markup TEXT NOT NULL,
      tag_map_json TEXT NOT NULL,
      translated_markup TEXT,
      status TEXT NOT NULL DEFAULT 'pending',
      glossary_issues TEXT,
      updated_at TEXT
);

CREATE TABLE IF NOT EXISTS alt_texts (
     id INTEGER PRIMARY KEY AUTOINCREMENT,
     document_id INTEGER NOT NULL REFERENCES documents(id),
     xpath TEXT NOT NULL,
     source_alt TEXT NOT NULL,
     translated_alt TEXT,
     status TEXT NOT NULL DEFAULT 'pending',
     updated_at TEXT
);

CREATE TABLE IF NOT EXISTS requests_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    request_kind TEXT NOT NULL,
    document_id INTEGER,
    batch_start TEXT,
    batch_end TEXT,
    model TEXT NOT NULL,
    prompt_hash TEXT NOT NULL,
    input_chars INTEGER NOT NULL,
    output_chars INTEGER,
    http_status INTEGER,
    status TEXT NOT NULL,
    error TEXT,
    created_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_paragraphs_status ON paragraphs(status);
CREATE INDEX IF NOT EXISTS idx_paragraphs_document ON paragraphs(document_id);
CREATE INDEX IF NOT EXISTS idx_alt_status ON alt_texts(status);
CREATE INDEX IF NOT EXISTS idx_alt_document ON alt_texts(document_id);