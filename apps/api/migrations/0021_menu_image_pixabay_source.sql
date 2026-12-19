-- Pixabay attribution/audit for imported menu images (additive, nullable).
-- Existing uploaded images keep NULL source columns via INSERT defaults.

ALTER TABLE menu_images ADD COLUMN pixabay_id INTEGER;
ALTER TABLE menu_images ADD COLUMN pixabay_page_url TEXT;
ALTER TABLE menu_images ADD COLUMN pixabay_contributor TEXT;

CREATE INDEX idx_menu_images_pixabay ON menu_images(pixabay_id) WHERE pixabay_id IS NOT NULL;
