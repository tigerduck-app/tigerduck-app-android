package org.ntust.app.tigerduck.appicon

import androidx.annotation.StringRes
import org.ntust.app.tigerduck.R

/**
 * The icons the launcher can show for the app, in the order Settings offers them, as on the
 * iPhone (tigerduck-app#1026): [DEFAULT], the build's own icon, which is Naihu, then each by name.
 *
 * Each is an `activity-alias` of MainActivityHost with the launcher's intent filter, named [alias]
 * in the manifest, and [LauncherIcons] keeps exactly one of them enabled. A launcher knows the
 * app's icon by that name, a home screen icon among it, so a released one never changes.
 * [DEFAULT]'s is `org.ntust.app.tigerduck.MainActivity`, the launcher's entry in every build before
 * the icons, so an update leaves the home screen as it was. [stored] is the iPhone's name for the
 * icon, kept per device ([org.ntust.app.tigerduck.data.preferences.AppIconPreference]); [DEFAULT]
 * stores nothing, so it follows whatever icon a later build makes its own, and the first icon of the
 * portal's order this build ships once one is applied ([defaultFor], MOCK-SPEC 3.5).
 */
enum class AppIcon(val stored: String?, val alias: String, @param:StringRes val title: Int, val icon: Int) {
    DEFAULT(null, "org.ntust.app.tigerduck.MainActivity", R.string.settings_app_icon_default, R.mipmap.ic_launcher),
    TIGER_DUCK("TigerDuck", "org.ntust.app.tigerduck.icon.TigerDuck", R.string.app_icon_name_tigerduck, R.mipmap.ic_launcher_tigerduck),
    NAIHU("Naihu", "org.ntust.app.tigerduck.icon.Naihu", R.string.app_icon_name_naihu, R.mipmap.ic_launcher_naihu),
    TIGER_DUCK_CHRISTMAS(
        "TigerDuckChristmas",
        "org.ntust.app.tigerduck.icon.TigerDuckChristmas",
        R.string.app_icon_name_tigerduck_christmas,
        R.mipmap.ic_launcher_tigerduck_christmas,
    ),
    TIGER_DUCK_FLAT("TigerDuckFlat", R.string.app_icon_name_tiger_duck_flat, R.mipmap.ic_launcher_tiger_duck_flat),
    TIGER_DUCK_NIGHT("TigerDuckNight", R.string.app_icon_name_tiger_duck_night, R.mipmap.ic_launcher_tiger_duck_night),
    TIGER_DUCK_MINT("TigerDuckMint", R.string.app_icon_name_tiger_duck_mint, R.mipmap.ic_launcher_tiger_duck_mint),
    TIGER_DUCK_SAKURA("TigerDuckSakura", R.string.app_icon_name_tiger_duck_sakura, R.mipmap.ic_launcher_tiger_duck_sakura),
    WHITE_TIGER("WhiteTiger", R.string.app_icon_name_white_tiger, R.mipmap.ic_launcher_white_tiger),
    COW("Cow", R.string.app_icon_name_cow, R.mipmap.ic_launcher_cow),
    PANDA("Panda", R.string.app_icon_name_panda, R.mipmap.ic_launcher_panda),
    SHARK("Shark", R.string.app_icon_name_shark, R.mipmap.ic_launcher_shark),
    ASTRONAUT("Astronaut", R.string.app_icon_name_astronaut, R.mipmap.ic_launcher_astronaut),
    PENGUIN_EMPEROR("PenguinEmperor", R.string.app_icon_name_penguin_emperor, R.mipmap.ic_launcher_penguin_emperor),
    PENGUIN_ROCKHOPPER("PenguinRockhopper", R.string.app_icon_name_penguin_rockhopper, R.mipmap.ic_launcher_penguin_rockhopper),
    PENGUIN_BLUE("PenguinBlue", R.string.app_icon_name_penguin_blue, R.mipmap.ic_launcher_penguin_blue),
    PENGUIN_GENTOO("PenguinGentoo", R.string.app_icon_name_penguin_gentoo, R.mipmap.ic_launcher_penguin_gentoo),
    PENGUIN_SCARF("PenguinScarf", R.string.app_icon_name_penguin_scarf, R.mipmap.ic_launcher_penguin_scarf),
    PENGUIN_PINK("PenguinPink", R.string.app_icon_name_penguin_pink, R.mipmap.ic_launcher_penguin_pink),
    PENGUIN_WHITE("PenguinWhite", R.string.app_icon_name_penguin_white, R.mipmap.ic_launcher_penguin_white),
    SKY_TONE("SkyTone", R.string.app_icon_name_sky_tone, R.mipmap.ic_launcher_sky_tone),
    SKY_MONO("SkyMono", R.string.app_icon_name_sky_mono, R.mipmap.ic_launcher_sky_mono),
    SKY_SNOW("SkySnow", R.string.app_icon_name_sky_snow, R.mipmap.ic_launcher_sky_snow),
    SKY_PATCH("SkyPatch", R.string.app_icon_name_sky_patch, R.mipmap.ic_launcher_sky_patch),
    SKY_SCARF("SkyScarf", R.string.app_icon_name_sky_scarf, R.mipmap.ic_launcher_sky_scarf),
    SKY_PEEK("SkyPeek", R.string.app_icon_name_sky_peek, R.mipmap.ic_launcher_sky_peek),
    SKY_SNOWDAY("SkySnowday", R.string.app_icon_name_sky_snowday, R.mipmap.ic_launcher_sky_snowday),
    CRAYON_DUCK("CrayonDuck", R.string.app_icon_name_crayon_duck, R.mipmap.ic_launcher_crayon_duck),
    PENCIL("Pencil", R.string.app_icon_name_pencil, R.mipmap.ic_launcher_pencil),
    WATERCOLOR("Watercolor", R.string.app_icon_name_watercolor, R.mipmap.ic_launcher_watercolor),
    WATERCOLOR_DUCK("WatercolorDuck", R.string.app_icon_name_watercolor_duck, R.mipmap.ic_launcher_watercolor_duck),
    BALL_PEN("BallPen", R.string.app_icon_name_ball_pen, R.mipmap.ic_launcher_ball_pen),
    CHALK("Chalk", R.string.app_icon_name_chalk, R.mipmap.ic_launcher_chalk),
    INK("Ink", R.string.app_icon_name_ink, R.mipmap.ic_launcher_ink),
    KNIT("Knit", R.string.app_icon_name_knit, R.mipmap.ic_launcher_knit),
    STAINED_GLASS("StainedGlass", R.string.app_icon_name_stained_glass, R.mipmap.ic_launcher_stained_glass),
    MOSAIC("Mosaic", R.string.app_icon_name_mosaic, R.mipmap.ic_launcher_mosaic),
    LOW_POLY("LowPoly", R.string.app_icon_name_low_poly, R.mipmap.ic_launcher_low_poly),
    CLAY("Clay", R.string.app_icon_name_clay, R.mipmap.ic_launcher_clay),
    LINOCUT("Linocut", R.string.app_icon_name_linocut, R.mipmap.ic_launcher_linocut),
    BLUEPRINT("Blueprint", R.string.app_icon_name_blueprint, R.mipmap.ic_launcher_blueprint),
    NEON("Neon", R.string.app_icon_name_neon, R.mipmap.ic_launcher_neon),
    PIXEL("Pixel", R.string.app_icon_name_pixel, R.mipmap.ic_launcher_pixel),
    HANDHELD("Handheld", R.string.app_icon_name_handheld, R.mipmap.ic_launcher_handheld),
    BLOCKY("Blocky", R.string.app_icon_name_blocky, R.mipmap.ic_launcher_blocky),
    SOLID_FACE_YELLOW("SolidFaceYellow", R.string.app_icon_name_solid_face_yellow, R.mipmap.ic_launcher_solid_face_yellow),
    SOLID_FACE_BLACK("SolidFaceBlack", R.string.app_icon_name_solid_face_black, R.mipmap.ic_launcher_solid_face_black),
    SOLID_FACE_BLUE("SolidFaceBlue", R.string.app_icon_name_solid_face_blue, R.mipmap.ic_launcher_solid_face_blue),
    SOLID_FACE_WHITE("SolidFaceWhite", R.string.app_icon_name_solid_face_white, R.mipmap.ic_launcher_solid_face_white),
    SOLID_FACE_RED("SolidFaceRed", R.string.app_icon_name_solid_face_red, R.mipmap.ic_launcher_solid_face_red),
    SOLID_FACE_GREEN("SolidFaceGreen", R.string.app_icon_name_solid_face_green, R.mipmap.ic_launcher_solid_face_green),
    SIDE_BLACK("SideBlack", R.string.app_icon_name_side_black, R.mipmap.ic_launcher_side_black),
    SIDE_ORANGE("SideOrange", R.string.app_icon_name_side_orange, R.mipmap.ic_launcher_side_orange),
    SIDE_GREEN("SideGreen", R.string.app_icon_name_side_green, R.mipmap.ic_launcher_side_green),
    GEO_BAUHAUS("GeoBauhaus", R.string.app_icon_name_geo_bauhaus, R.mipmap.ic_launcher_geo_bauhaus),
    GEO_PEEK("GeoPeek", R.string.app_icon_name_geo_peek, R.mipmap.ic_launcher_geo_peek),
    GEO_EGG("GeoEgg", R.string.app_icon_name_geo_egg, R.mipmap.ic_launcher_geo_egg),
    GEO_PAW("GeoPaw", R.string.app_icon_name_geo_paw, R.mipmap.ic_launcher_geo_paw),
    GEO_FOOT("GeoFoot", R.string.app_icon_name_geo_foot, R.mipmap.ic_launcher_geo_foot),
    GEO_TILES("GeoTiles", R.string.app_icon_name_geo_tiles, R.mipmap.ic_launcher_geo_tiles),
    GEO_SQUARE("GeoSquare", R.string.app_icon_name_geo_square, R.mipmap.ic_launcher_geo_square),
    LETTER_TD("LetterTD", R.string.app_icon_name_letter_td, R.mipmap.ic_launcher_letter_td),
    LETTER_TIGER("LetterTiger", R.string.app_icon_name_letter_tiger, R.mipmap.ic_launcher_letter_tiger),
    LETTER_LOWER("LetterLower", R.string.app_icon_name_letter_lower, R.mipmap.ic_launcher_letter_lower),
    LETTER_CRAYON("LetterCrayon", R.string.app_icon_name_letter_crayon, R.mipmap.ic_launcher_letter_crayon),
    LETTER_WATERCOLOR("LetterWatercolor", R.string.app_icon_name_letter_watercolor, R.mipmap.ic_launcher_letter_watercolor),
    GLASS_PAW("GlassPaw", R.string.app_icon_name_glass_paw, R.mipmap.ic_launcher_glass_paw),
    GLASS_FACE("GlassFace", R.string.app_icon_name_glass_face, R.mipmap.ic_launcher_glass_face),
    GLASS_NIGHT("GlassNight", R.string.app_icon_name_glass_night, R.mipmap.ic_launcher_glass_night),
    ;

    /** One named in the manifest as the iPhone names it, as every icon but [DEFAULT] is. */
    constructor(stored: String, @StringRes title: Int, icon: Int) : this(stored, "org.ntust.app.tigerduck.icon.$stored", title, icon)

    companion object {
        /** What Settings shows first; the rest go under [others], as on the iPhone (tigerduck-app#1383). */
        val main: List<AppIcon> = listOf(DEFAULT, TIGER_DUCK, TIGER_DUCK_CHRISTMAS)
        val others: List<AppIcon> = entries - main.toSet()

        /** The icon [stored] names, or [DEFAULT] for nothing or a name this build does not have. */
        fun of(stored: String?): AppIcon = stored?.let(::named) ?: DEFAULT

        /**
         * The icon [name] names, by the iPhone's name for it, which is also the last part of its
         * alias's; null for [DEFAULT], which has none, and for an icon this build does not ship.
         */
        fun named(name: String): AppIcon? = entries.firstOrNull { it.stored != null && it.stored == name }

        /**
         * What [DEFAULT] shows for the portal's icon [order] (`icon_order` of `GET /v4/app-home`,
         * first choice first): the first icon of it this build ships, else the build's own, which is
         * [DEFAULT]'s alias. No order yet, null, is the build's own too (MOCK-SPEC 3.5).
         */
        fun defaultFor(order: List<String>?): AppIcon = order.orEmpty().firstNotNullOfOrNull(::named) ?: DEFAULT

        /**
         * The icons this build ships, by name, as the device registration reports them (`app_icons`),
         * which the portal's Default icon order chooses among: the iPhone's names, so one order serves
         * both apps, and the build's own among them, as the iPhone's.
         */
        val shippedNames: List<String> get() = entries.mapNotNull { it.stored }
    }
}
