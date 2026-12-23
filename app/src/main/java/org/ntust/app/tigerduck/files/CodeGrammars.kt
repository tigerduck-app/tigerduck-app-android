package org.ntust.app.tigerduck.files

import org.ntust.app.tigerduck.files.CodeGrammar.Block
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.BACKTICK
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.C_COMMENT
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.DOUBLE
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.NESTED_COMMENT
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.RAW_TRIPLE
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.SINGLE
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.TRIPLE
import org.ntust.app.tigerduck.files.CodeGrammar.Companion.TRIPLE_SINGLE
import org.ntust.app.tigerduck.files.CodeGrammar.Quote

/** The grammars of the languages [SourceLanguages] names, each built when a file first needs it. */
internal object CodeGrammars {

    fun of(language: String): CodeGrammar? = grammars[language]?.value

    private val SLASHES = listOf("//")
    private val HASH = listOf("#")

    private const val C_WORDS = "auto break case char const continue default do double else enum extern float for goto if inline int long " +
        "register restrict return short signed sizeof static struct switch typedef union unsigned void volatile while bool true false " +
        "NULL size_t ssize_t int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t _Bool _Atomic _Static_assert"
    private const val CPP_WORDS = "$C_WORDS alignas alignof and asm catch char8_t char16_t char32_t class co_await co_return co_yield " +
        "concept consteval constexpr constinit const_cast decltype delete dynamic_cast explicit export final friend mutable namespace " +
        "new noexcept not nullptr operator or override private protected public reinterpret_cast requires static_assert static_cast " +
        "template this thread_local throw try typeid typename using virtual wchar_t xor string vector map set"
    private const val JS_WORDS = "as async await break case catch class const continue debugger default delete do else export extends " +
        "false finally for from function get if import in instanceof let new null of return set static super switch this throw true try " +
        "typeof undefined var void while with yield NaN Infinity"
    private const val TS_WORDS = "$JS_WORDS abstract any asserts bigint boolean declare enum implements infer interface is keyof module " +
        "namespace never number object override private protected public readonly satisfies string symbol type unique unknown"
    private const val JAVA_WORDS = "abstract assert boolean break byte case catch char class const continue default do double else enum " +
        "extends false final finally float for goto if implements import instanceof int interface long native new null package permits " +
        "private protected public record return sealed short static strictfp super switch synchronized this throw throws transient true " +
        "try var void volatile while yield"

    private fun c(words: String, vararg quotes: Quote, annotation: Char? = null) = CodeGrammar(
        words, SLASHES, listOf(C_COMMENT), listOf(DOUBLE, SINGLE, *quotes), directive = '#', annotation = annotation, quotedDigits = true,
    )

    private fun script(words: String, vararg quotes: Quote) =
        CodeGrammar(words, SLASHES, listOf(C_COMMENT), listOf(DOUBLE, SINGLE, BACKTICK, *quotes), annotation = '@', wordExtras = "$")

    private fun style(lineComments: List<String>, variable: Char? = null) = CodeGrammar(
        "important", lineComments, listOf(C_COMMENT), annotation = '@', variable = variable,
        wordExtras = "-", keySeparator = ':', keysAfter = "{;-",
    )

    private val CPP_RAW = Quote("R\"(", ")\"", escapes = false, spansLines = true)

    private val cFamily = mapOf(
        "c" to lazy { c(C_WORDS) },
        "cpp" to lazy { c(CPP_WORDS, CPP_RAW) },
        "arduino" to lazy { c("$CPP_WORDS byte word boolean String setup loop HIGH LOW INPUT OUTPUT INPUT_PULLUP LED_BUILTIN Serial", CPP_RAW) },
        "objectivec" to lazy {
            c(
                "$CPP_WORDS id self super nil Nil YES NO BOOL SEL IMP instancetype in out inout strong weak copy assign nonatomic atomic " +
                    "readonly readwrite nullable nonnull",
                Quote("@\"", "\""), annotation = '@',
            )
        },
        "csharp" to lazy {
            CodeGrammar(
                "abstract as async await base bool break byte case catch char checked class const continue decimal default delegate do " +
                    "double dynamic else enum event explicit extern false finally fixed float for foreach get goto if implicit in init int " +
                    "interface internal is lock long namespace new null object operator out override params partial private protected " +
                    "public readonly record ref return sbyte sealed set short sizeof stackalloc static string struct switch this throw " +
                    "true try typeof uint ulong unchecked unsafe ushort using var virtual void volatile when where while yield",
                SLASHES, listOf(C_COMMENT), listOf(DOUBLE, SINGLE, Quote("@\"", "\"", escapes = false, spansLines = true), RAW_TRIPLE), directive = '#',
            )
        },
        "java" to lazy { CodeGrammar(JAVA_WORDS, SLASHES, listOf(C_COMMENT), listOf(DOUBLE, SINGLE, TRIPLE), annotation = '@') },
        "kotlin" to lazy { kotlin() },
        "gradle" to lazy {
            CodeGrammar(
                "$JAVA_WORDS as def in trait plugins dependencies repositories allprojects subprojects buildscript task apply",
                SLASHES, listOf(C_COMMENT), listOf(DOUBLE, SINGLE, TRIPLE, TRIPLE_SINGLE), annotation = '@',
            )
        },
        "scala" to lazy {
            CodeGrammar(
                "abstract case catch class def do else enum export extends extension false final finally for forSome given if implicit " +
                    "import lazy match new null object override package private protected return sealed super switch then this throw " +
                    "trait true try type using val var while with yield",
                SLASHES, listOf(NESTED_COMMENT), listOf(DOUBLE, SINGLE, RAW_TRIPLE), annotation = '@', lifetimes = true,
            )
        },
        "swift" to lazy {
            CodeGrammar(
                "actor any as associatedtype async await break case catch class continue convenience default defer deinit didSet do " +
                    "dynamic else enum extension fallthrough false fileprivate final for func get guard if import in indirect infix init " +
                    "inout internal is isolated lazy let mutating nil nonisolated nonmutating open operator optional override postfix " +
                    "precedencegroup prefix private protocol public repeat required rethrows return self Self set some static struct " +
                    "subscript super switch throw throws true try typealias unowned var weak where while willSet",
                SLASHES, listOf(NESTED_COMMENT), listOf(DOUBLE, TRIPLE, Quote("#\"", "\"#", escapes = false)), directive = '#', annotation = '@',
            )
        },
        "go" to lazy {
            CodeGrammar(
                "any bool break byte case chan complex64 complex128 const continue default defer else error fallthrough false float32 " +
                    "float64 for func go goto if import int int8 int16 int32 int64 interface iota map nil package range return rune " +
                    "select string struct switch true type uint uint8 uint16 uint32 uint64 uintptr var",
                SLASHES, listOf(C_COMMENT), listOf(DOUBLE, SINGLE, Quote("`", escapes = false, spansLines = true)),
            )
        },
        "rust" to lazy {
            CodeGrammar(
                "as async await bool box break char const continue crate dyn else enum extern f32 f64 false fn for i8 i16 i32 i64 i128 " +
                    "if impl in isize let loop match mod move mut pub ref return self Self static str String struct super trait true type " +
                    "u8 u16 u32 u64 u128 union unsafe use usize Vec Option Some None Result Ok Err where while",
                SLASHES, listOf(NESTED_COMMENT),
                listOf(DOUBLE, SINGLE, Quote("r\"", "\"", escapes = false, spansLines = true), Quote("r#\"", "\"#", escapes = false, spansLines = true)),
                lifetimes = true,
            )
        },
        "dart" to lazy {
            CodeGrammar(
                "$JAVA_WORDS as async await bool covariant deferred dynamic export extension external factory Function get hide in is " +
                    "late library mixin num on operator part required rethrow set show String sync typedef with",
                SLASHES, listOf(NESTED_COMMENT), listOf(DOUBLE, SINGLE, TRIPLE, TRIPLE_SINGLE), annotation = '@',
            )
        },
        "javascript" to lazy { script(JS_WORDS) },
        "typescript" to lazy { script(TS_WORDS) },
        "php" to lazy {
            CodeGrammar(
                "abstract and array as bool break callable case catch class clone const continue declare default do echo else elseif " +
                    "empty enum extends false final finally float fn for foreach function global if implements include include_once " +
                    "instanceof int interface isset list match mixed namespace new null or print private protected public readonly require " +
                    "require_once return static string switch throw trait true try unset use var void while xor yield",
                listOf("//", "#"), listOf(C_COMMENT), variable = '$',
            )
        },
        "protobuf" to lazy {
            CodeGrammar(
                "bool bytes double enum extend extensions false fixed32 fixed64 float import int32 int64 map max message oneof option " +
                    "optional package public repeated required reserved returns rpc service sfixed32 sfixed64 sint32 sint64 stream string " +
                    "syntax to true uint32 uint64 weak",
                SLASHES, listOf(C_COMMENT),
            )
        },
    )

    private fun kotlin() = CodeGrammar(
        "abstract actual annotation as break by catch class companion const constructor continue crossinline data delegate do else enum " +
            "expect external false final finally for fun get if import in infix init inline inner interface internal is lateinit noinline " +
            "null object open operator out override package private protected public reified return sealed set super suspend tailrec " +
            "this throw true try typealias typeof val value var vararg when where while",
        SLASHES, listOf(NESTED_COMMENT), listOf(DOUBLE, SINGLE, RAW_TRIPLE), annotation = '@',
    )

    private val scripting = mapOf(
        "python" to lazy {
            CodeGrammar(
                "and as assert async await break case class continue def del elif else except False finally for from global if import in " +
                    "is lambda match None nonlocal not or pass raise return self True try while with yield",
                HASH, quotes = listOf(DOUBLE, SINGLE, TRIPLE, TRIPLE_SINGLE), annotation = '@',
            )
        },
        "ruby" to lazy {
            CodeGrammar(
                "alias and attr_accessor attr_reader attr_writer begin break case class def defined? do else elsif end ensure extend " +
                    "false for if in include module next nil not or private protected public raise redo require require_relative rescue " +
                    "retry return self super then true undef unless until when while yield",
                HASH, listOf(Block("=begin", "=end", ownLine = true)), annotation = '@', variable = '$', wordExtras = "?", spacedComments = true,
            )
        },
        "perl" to lazy {
            CodeGrammar(
                "and cmp continue default defined delete die do each else elsif eq exists for foreach ge given gt if last le local lt my " +
                    "ne next no not or our package print printf push redo ref require return say shift sub undef unless until use when while xor",
                HASH, variable = '$', spacedComments = true,
            )
        },
        "lua" to lazy {
            CodeGrammar(
                "and break do else elseif end false for function goto if in local nil not or repeat return self then true until while",
                listOf("--"), listOf(Block("--[[", "]]")), listOf(DOUBLE, SINGLE, Quote("[[", "]]", escapes = false, spansLines = true)),
            )
        },
        "r" to lazy {
            CodeGrammar(
                "break else FALSE for function if in Inf library NA NaN next NULL repeat require return source TRUE while",
                HASH, wordExtras = ".",
            )
        },
        "julia" to lazy {
            CodeGrammar(
                "abstract baremodule begin break catch const continue do else elseif end export false finally for function global if " +
                    "import in isa let local macro missing module mutable nothing primitive quote return struct true try type using where while",
                HASH, listOf(Block("#=", "=#", nests = true)), listOf(DOUBLE, SINGLE, TRIPLE), annotation = '@', wordExtras = "!", primes = true,
            )
        },
        "matlab" to lazy {
            CodeGrammar(
                "break case catch classdef continue else elseif end events for function global if methods otherwise parfor persistent " +
                    "properties return spmd switch true false try while",
                listOf("%", "#"), listOf(Block("%{", "%}", nests = true, ownLine = true)),
                listOf(Quote("\"", escapes = false), Quote("'", escapes = false)), primes = true,
            )
        },
        "awk" to lazy {
            CodeGrammar(
                "BEGIN break continue delete do else END exit for function getline gsub if in length match next print printf return split " +
                    "sprintf sub substr tolower toupper while NF NR FS OFS RS ORS FILENAME",
                HASH, quotes = listOf(DOUBLE), variable = '$',
            )
        },
        "bash" to lazy {
            CodeGrammar(
                "break case cd continue declare do done echo elif else esac eval exec exit export false fi for function if in local printf " +
                    "read readonly return select set shift source test then trap true typeset unset until while",
                HASH, variable = '$', spacedComments = true,
            )
        },
        "applescript" to lazy {
            CodeGrammar(
                "and as before begin by considering contains continue copy div does each else end equal error every exit false first from " +
                    "get given global if in into is it its last local me missing mod my not of on or property put repeat return set some " +
                    "tell than the then through times to true try until value whose while with without",
                listOf("--", "#"), listOf(Block("(*", "*)", nests = true)), listOf(DOUBLE), ignoresCase = true,
            )
        },
    )

    private val functional = mapOf(
        "haskell" to lazy {
            CodeGrammar(
                "case class data default deriving do else family foreign forall if import in infix infixl infixr instance let module " +
                    "newtype of qualified then type where True False Nothing Just",
                listOf("--"), listOf(Block("{-", "-}", nests = true)), wordExtras = "'", lifetimes = true,
            )
        },
        "elm" to lazy {
            CodeGrammar(
                "alias as case else exposing if import in infix let module of port then type where True False Nothing Just",
                listOf("--"), listOf(Block("{-", "-}", nests = true)), listOf(DOUBLE, SINGLE, TRIPLE), primes = true,
            )
        },
        "elixir" to lazy {
            CodeGrammar(
                "after alias and case catch cond def defdelegate defexception defimpl defmacro defmodule defp defprotocol defstruct do " +
                    "else end false fn for if import in nil not or quote raise receive require rescue true try unless unquote use when with",
                HASH, quotes = listOf(DOUBLE, SINGLE, TRIPLE), annotation = '@', wordExtras = "?!",
            )
        },
        "erlang" to lazy {
            CodeGrammar(
                "after and andalso band begin bnot bor bsl bsr bxor case catch cond div end false fun if let maybe not of or orelse " +
                    "receive rem true try undefined when xor",
                listOf("%"),
            )
        },
        "clojure" to lazy { lisp("def defn defn- defmacro defmulti defmethod defprotocol defrecord deftype fn if if-let if-not let letfn loop ns recur do doseq dotimes for when when-let when-not cond case try catch finally throw require import nil true false") },
        "lisp" to lazy { lisp("and case cond defclass defconst defconstant defgeneric defmacro defmethod defparameter defstruct defun defvar dolist dotimes flet if labels lambda let let* loop nil not or progn quote return setf setq t unless when") },
        "nix" to lazy {
            CodeGrammar(
                "assert else false if import in inherit let null or rec then true with",
                HASH, listOf(C_COMMENT), listOf(Quote("\"", spansLines = true), Quote("''", escapes = false, spansLines = true)), wordExtras = "-'",
            )
        },
    )

    private fun lisp(words: String) =
        CodeGrammar(words, listOf(";"), listOf(Block("#|", "|#", nests = true)), listOf(DOUBLE), wordExtras = "-*+!?<>=/")

    private val data = mapOf(
        "json" to lazy { CodeGrammar("true false null", SLASHES, listOf(C_COMMENT), listOf(DOUBLE), quotedKeys = true) },
        "yaml" to lazy {
            CodeGrammar(
                "true false null yes no on off", HASH, wordExtras = "-./", keySeparator = ':', keysAfter = "-", quotedKeys = true, spacedComments = true, primes = true,
            )
        },
        "toml" to lazy {
            CodeGrammar(
                "true false inf nan", HASH, quotes = listOf(DOUBLE, Quote("'", escapes = false), TRIPLE, TRIPLE_SINGLE),
                wordExtras = "-.", keySeparator = '=',
            )
        },
        "css" to lazy { style(emptyList()) },
        "scss" to lazy { style(SLASHES, variable = '$') },
        "less" to lazy { style(SLASHES) },
        "sql" to lazy {
            CodeGrammar(
                "add all alter and any as asc auto_increment begin between bigint blob boolean by cascade case cast char check column commit " +
                    "constraint create cross current_timestamp database date datetime decimal declare default delete desc distinct double " +
                    "drop else end except exec exists false fetch float for foreign from full function grant group having if in index inner " +
                    "insert int integer intersect into is join key left like limit not null numeric offset on or order outer over partition " +
                    "primary procedure references replace return returns revoke right rollback row rows select set smallint table text " +
                    "then time timestamp tinyint to top transaction trigger true truncate union unique update use using values varchar " +
                    "view when where while with",
                listOf("--"), listOf(C_COMMENT), listOf(Quote("'", escapes = false), Quote("\"", escapes = false), Quote("`", escapes = false)),
                ignoresCase = true, variable = '@',
            )
        },
        "graphql" to lazy {
            CodeGrammar(
                "directive enum extend false fragment implements input interface mutation null on query repeatable scalar schema " +
                    "subscription true type union Boolean Float ID Int String",
                HASH, quotes = listOf(DOUBLE, TRIPLE), annotation = '@', variable = '$',
            )
        },
        "makefile" to lazy {
            CodeGrammar(
                "define else endef endif export ifdef ifeq ifndef ifneq include override private undefine unexport vpath",
                HASH, wordExtras = "-./%", keySeparator = ':', spacedComments = true,
            )
        },
        "dockerfile" to lazy {
            CodeGrammar(
                "add arg cmd copy entrypoint env expose from healthcheck label maintainer onbuild run shell stopsignal user volume workdir",
                HASH, variable = '$', ignoresCase = true, spacedComments = true, keywordsLeadLines = true,
            )
        },
        "latex" to lazy { CodeGrammar(lineComments = listOf("%"), quotes = emptyList(), command = '\\') },
        "vbnet" to lazy {
            basic(
                "addhandler and andalso as boolean byref byte byval call case catch class const continue date decimal delegate dim directcast " +
                    "do double each else elseif end enum erase error event exit false finally for friend function get gettype handles if " +
                    "implements imports in inherits integer interface is isnot let lib like long loop me mod module mustinherit " +
                    "mustoverride mybase namespace new next not nothing notoverridable object of on operator option optional or orelse " +
                    "overloads overridable overrides paramarray partial private property protected public raiseevent readonly redim return " +
                    "select set shadows shared short single static step stop string structure sub synclock then throw to true try " +
                    "trycast typeof using when while with withevents writeonly xor",
            )
        },
        "basic" to lazy {
            basic(
                "and as call case close cls const data declare def dim do else elseif end error exit false field for function get gosub goto " +
                    "if input integer let line loop lprint mod new next not on open or option print private public put randomize read " +
                    "redim resume return run select set single step stop string sub swap then to true until wend while with write xor",
            )
        },
        "delphi" to lazy {
            CodeGrammar(
                "and array as asm begin boolean byte case char class const constructor destructor div do downto else end except exports " +
                    "external false file finalization finally for function goto if implementation in inherited initialization inline integer " +
                    "interface is label library mod nil not object of on operator or out overload override packed private procedure program " +
                    "property protected public published raise real record repeat resourcestring result set shl shr string then threadvar " +
                    "to true try type unit until uses var virtual while with writeln xor",
                SLASHES, listOf(Block("{", "}"), Block("(*", "*)")), listOf(Quote("'", escapes = false)), ignoresCase = true,
            )
        },
    )

    private fun basic(words: String) =
        CodeGrammar(words, listOf("'", "rem "), quotes = listOf(Quote("\"", escapes = false)), ignoresCase = true, directive = '#')

    private val grammars = cFamily + scripting + functional + data
}
