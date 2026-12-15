# Tripventory semantic design system

Binding supplement to [Product Principles §5](PRODUCT_PRINCIPLES.md#5-premium-coherent-ui-mandatory). One dark-only Material 3 design system across Android, iOS and Web. Reuse the theme and established components; do not build a parallel UI toolkit.

| Role | Token | Meaning |
|---|---|---|
| Background | `#101522` | App canvas |
| Surface | `#202A3C` | Cards and meaningful content groups |
| Brand | `#879CF3` | Navigation, primary actions, links and selection |
| Success | `#48B591` | Confirmed visit, completed operation or confirmed observation |
| Achievement | `#DEB878` | Earned milestones and exceptional accomplishments |
| Warning | `#FFB96D` | Caution or incomplete/uncertain result |
| Error | Material error | Failure or destructive action |
| Metadata | onSurfaceVariant | Supporting facts and inactive information |

Use `TripventoryTheme.kt` and `TripventorySemanticColors`. Secondary is a quiet blue-neutral interaction role, not success. Keep action color blue before confirmation (including Mark visited); green only for authoritative confirmed state, never for a prediction, filter selection or pending write. Use an icon or text as well as color. Gold is not a default filter, rank or membership color. Existing map/data visualization and independent export palettes have their own legitimate semantics. `RarityTier.accent()` remains independent; never remap its six colors to success or achievement or change TP.

## Component vocabulary

- Cards: default theme medium (16 dp), large hero (22 dp), neutral surfaces. Use elevation/container roles and 4/8 dp rhythm; avoid gratuitous nested cards, color floods, gradients and borders. Rarity is a restrained accent, not the entire background.
- Actions: reuse ActionPill and Material buttons, one clear primary action; disabled, focus, hover and pressed states remain discernible. Filter selection uses brand or tonal blue, with explicit selected semantics.
- References: reuse PromptSentence, PlaceChip, AirportChipDialog, SightChipDialog and canonical entity identity. Rounded clickable IATA codes and known place names open the corresponding entity; rarity tint may be secondary. Never infer identity from text. Preserve localized wrapping and keyboard behavior.
- Headings and labels: theme typography; one clear title, smaller section headings, muted metadata, tabular metrics; don't give every fact a colored pill.
- Icons: shared TripventoryIcons/StatIcons and collectible art; no feature-specific icon family. Informational icons are neutral by default.
- All changed components retain functionality, 48 dp default targets, AA contrast, non-color cues, 200% text and seven-locale layout. Inspect actual current mobile and desktop CI captures; green functional CI is not visual approval.

When touching an existing feature, migrate conflicting color roles and reuse existing components within scope. The initial palette migration is not a claim that every legacy component has been visually audited.
