# Icons of the Studios

## Build: png from svg

`MakeIcons` runs before the resources of the engine are processed. It converts each
`name.svg` of `engine/src/com/twinsoft/convertigo/beans` (but the `_web.svg` ones) to
`name_16x16.png` and `name_32x32.png`, ignored by git, and lists them in the `.gitignore` of
that folder.

## Generation: svg from Material Design Icons

`ThemeIcons` draws the icons of the Convertigo objects and of the Studio actions with glyphs of
[Material Design Icons](https://pictogrammers.com/library/mdi/) (Apache License 2.0), read in
the `@iconify-json/mdi` package of the web Studio. It runs by hand, after the `npm install` of
the web Studio, and its svg files are committed:

```bash
./gradlew :convertigo-svg-icons:generateThemeIcons
```

- `objects.tsv` gives, for each object, its outline glyph, its filled glyph and its family
  (Convertigo, connectors and transactions, logic, data, user interface, neutral). An object
  of the engine gets `name.svg` for the light theme, `name_dark.svg` for the dark theme and
  `name_web.svg` for the web Studio. A node of the Studio tree that is not an object
  (`studio/icons/tree`: virtual folders, colored by the family of their content) gets
  `name.svg` and `name_dark.svg` like an object of the engine. A Studio copy of an object icon
  (menus, editors) is drawn by Eclipse with any theme: it gets one `name.svg`, in the mid tone
  of its family.
- `actions.tsv` gives, for each action of the Studio, its glyphs and its family (neutral,
  Convertigo, run, debug, stop): blue for the first three, orange for debug and stop (delete).
  An action gets `name.svg`, in a mid tone readable on the light and dark themes, which Eclipse
  draws with both, and `name_dark.svg` (`name_dark_NNxNN.svg` for `name_NNxNN.svg`), in the
  neon tone of the dark theme, used where the Studio sets the icon itself.
- `palette.properties` chooses the direction of the drawing (A outline, B duotone by family,
  C filled) and its colors. Changing the direction or a color is a change of this file and a
  new generation: the Studios read the generated files.

## Themes

- The Eclipse Studio uses the `name_dark` variant of an image with the dark theme
  (`SwtUtils.createImage`), and the icons of `icons/eclipse` for the Eclipse views of its
  perspective, the common commands of the menus and toolbars (by command id) and the toolbars
  of the Properties, Console and Project Explorer views; with the dark theme, it also gives the
  actions of `plugin.xml` their `name_dark` variant in the menus and toolbars (`EclipseIcons`).
- The web Studio draws `name_web.svg` in `currentColor`. With the B and C directions, the
  family of the object sets the color with the CSS variable `--c8o-icon-<family>`, and the
  opacity of the filled glyph with `--c8o-icon-duotone`. An element that sets
  `--c8o-icon-color` (for instance to `currentColor`, on a disabled object) gives that color to
  every object icon it contains.
- `database_objects.GetIcon` serves the png of the light theme, for the older Studios.

## Origin of the other icons

The `_web.svg` icons that `ThemeIcons` does not generate were added in December 2023 from
exports of several icon sets (`width="1em"`, view boxes of 16 to 2048 units); their source was
not recorded.
