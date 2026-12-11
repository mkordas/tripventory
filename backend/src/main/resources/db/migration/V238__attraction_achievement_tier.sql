-- Difficulty/importance of a manually confirmed attraction achievement; fixed TP weights come from the rarity tier in code.
ALTER TABLE attraction_achievement
    ADD COLUMN tier VARCHAR(12) NOT NULL DEFAULT 'COMMON'
        CHECK (tier IN ('COMMON', 'UNCOMMON', 'RARE', 'EPIC', 'LEGENDARY', 'MYTHIC'));
