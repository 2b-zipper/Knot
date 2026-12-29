# MappingHarness

LINE を起動せずに Android 端末やエミュレータ上で DexKit 検索とマッピング解決を実行する debug ビルド用 CLI

## セットアップ

Root 不要

### 1. APK の配置

PC 側から Debug APK と対象 LINE APK を転送

```sh
adb shell "mkdir -p /data/local/tmp/knot/lib /data/local/tmp/knot/apks"
adb push <debug.apk> /data/local/tmp/knot/knot.apk
adb push <version>.apk /data/local/tmp/knot/apks/<version>.apk
```

- LINE の単一 APK は `https://2ipper.com/apk` から取得可能
- 端末にインストール済みの LINE を使う場合は、端末側で `pm path jp.naver.line.android` の `package:` 以降のパスを指定
- split APK 環境で `resources.arsc` が `base.apk` 以外に分離していると `resolve` と `users id` が失敗するため、単一 APK を使用

### 2. `libdexkit.so` の展開

`adb shell` に入って作業ディレクトリへ移動し、端末の ABI に一致する `libdexkit.so` を展開

```sh
adb shell
cd /data/local/tmp/knot
abi=$(getprop ro.product.cpu.abi)
rm -rf lib && mkdir lib && unzip -o -q -j knot.apk "lib/$abi/libdexkit.so" -d lib
```

## 実行方法

`adb shell` 内で `/data/local/tmp/knot` に移動した状態で実行

```sh
CLASSPATH=knot.apk app_process -Djava.library.path=lib [<jvm_props>] / app.zipper.knot.mapping.MappingHarness <mode> <apk> [args...]
```

- 引数なし、または `-h` / `--help` / `help` で usage を出力
- `<jvm_props>` は `/` より前に指定

| `<jvm_props>` | 対象モード | 用途 |
|---|---|---|
| `-Dknot.checkLocal=true` | `resolve` | `LocalMatch` の結果を DexKit 検索結果と突き合わせ、不一致をログ出力 |
| `-Dknot.threads=<N>` | `resolve` | DexKit の検索スレッド数を `<N>` に設定 |

## モード

- 以下は `MappingHarness` 以降の引数のみ記載
- 型名・クラス名・パッケージ名は `readers` を除きドット区切り（内部クラスは `<pkg>.<Outer>$<Inner>`、配列は `<type>[]`）
- `$` や `;`、`>` を含む引数はシングルクォートで囲む

### `resolve`

全マッピングルールを実行（`<apk>` は複数指定・`apks/*.apk` のようなワイルドカード可）

```text
resolve apks/<version>.apk
resolve apks/*.apk
```

出力:

```text
=== apks/<version>.apk
# <knot_log_line>
<key>\t<value>
...
# <ms> ms, resolved <ok>/<total>, unresolved <n>, errors <count>, fallbacks <count>
# unresolved: <key1>, <key2>, ...
```

- `#` 始まりの行: ログ・サマリー・未解決キー一覧（未解決がある場合のみ出力）
- `fallbacks`: パッケージ等のスコープ検索でヒットせず全探索へフォールバックした回数（発生時は `# Knot: mapping fallback at ...` も出力）
- それ以外: タブ区切りの解決結果

ルール変更前後の比較は `#` 行を除いて diff を取る

```sh
CLASSPATH=knot.apk app_process -Djava.library.path=lib / app.zipper.knot.mapping.MappingHarness resolve apks/*.apk | grep -v '^#' > after.tsv
diff -u before.tsv after.tsv
```

### `describe`

指定クラスの継承元、実装インタフェース、修飾子フラグ（16進数）、アノテーション、フィールド、メソッド（`strings` / `fields` / `calls`）を出力

```text
describe apks/<version>.apk '<className>' ['<className2>' ...]
```

出力:

```text
class <className> extends <superClass> implements [<iface>...] flags 0x<hex> annos [<anno>...]
  field 0x<hex> <type> <name>
  method 0x<hex> <retType> <name>[<paramTypes...>] strings=[...] fields=[r|w <cls>-><field>, ...] calls=[<descriptor>, ...]
```

### `users`

リソース ID・数値定数・文字列・型継承・アノテーションの参照元を検索

```text
users apks/<version>.apk <kind> '<what>'
```

| `<kind>` | `<what>` の形式 | 出力 |
|---|---|---|
| `id` | `<type>/<name>`（例: `drawable/<res_name>`） | 先頭に `id 0x<hex>`、続けて `<class>#<method>` |
| `num` | 整数定数（10進数または `0x` 始まり16進数） | `<class>#<method> [<paramTypes...>]` |
| `string` | 文字列定数（完全一致） | `<class>#<method>` |
| `impl` | クラス名またはインタフェース名 | 実装クラス、サブクラス（`<class> (subclass)`） |
| `anno` | アノテーション内の文字列（完全一致、`@DebugMetadata` のコルーチン名など） | 一致するアノテーションを持つクラス名 |

```text
users apks/<version>.apk id drawable/<res_name>
users apks/<version>.apk num 0x7f0b0000
users apks/<version>.apk string '<literal>'
```

### `match`

JSON で条件を指定し、一致するクラス名を 1 行 1 件で出力

```text
match apks/<version>.apk '{"pkg":"<pkg>","fields":["android.content.Context"],"strings":["<literal>"]}'
match apks/<version>.apk @query.json
```

`@` 始まりの場合は端末上の JSON ファイル（UTF-8）から読み込み

指定可能な JSON キー:

| キー | 型 | 照合条件 |
|---|---|---|
| `pkg` | `string` | 検索対象パッケージの絞り込み（ドット区切り） |
| `super` | `string` | 親クラス名 |
| `superMatch` | `object` | 親クラスの条件（入れ子 JSON） |
| `ifaces` | `string[]` | 実装インタフェース名 |
| `ifaceMatch` | `object[]` | 実装インタフェースの条件（入れ子 JSON 配列） |
| `mods` | `int` | `java.lang.reflect.Modifier` のビットマスク |
| `fields` | `string[]` | 保持するフィールドの型名 |
| `fieldNames` | `string[]` | 保持するフィールド名 |
| `usesFields` | `string[]` | メソッド内で参照するフィールド名 |
| `usesNumbers` | `number[]` | メソッド内で参照する数値定数 |
| `strings` | `string[]` | メソッド内で使用する文字列定数（完全一致） |
| `methods` | `object[]` | メソッド条件配列（`{"ctor": bool, "ret": "<type>"\|null, "params": ["<type>"\|null, ...]}`） |
| `methodCount` | `int` | クラス内のメソッド数 |
| `fieldCount` | `int` | クラス内のフィールド数 |

`methods` 内の `ctor: true` はコンストラクタ（`ret` 不要）、`params` は必須（引数なしは `[]`）、`ret` や `params` 要素の `null` は任意の型に一致するワイルドカード

### `refs`

指定した型を参照している箇所（フィールド保持クラス、戻り値にするメソッド、コンストラクタ呼び出し元）を出力

```text
refs apks/<version>.apk '<typeName>' ['<typeName2>' ...]
```

出力:

```text
== <typeName>
field <className> <fieldName>
returns <className> <methodName>
new <callerClassName> <callerMethodName>
```

### `readers`

指定フィールドの読み取り箇所を出力

```text
readers apks/<version>.apk '<fieldDescriptor>' ['<fieldDescriptor2>' ...]
```

記述子の形式は `L<pkg>/<Class>;-><field>:<fieldTypeDescriptor>`（`.` は `/`、内部クラスは `$`、プリミティブは `I`/`J`/`Z` 等、配列は先頭に `[`）

| フィールドの型 | 記述子例 |
|---|---|
| 参照型 | `L<pkg>/<Class>;-><field>:Ljava/lang/String;` |
| 内部クラス | `L<pkg>/<Outer>$<Inner>;-><field>:Landroid/content/Context;` |
| プリミティブ（`boolean` / `int` / `long`） | `L<pkg>/<Class>;-><field>:Z` |
| 配列（`String[]`） | `L<pkg>/<Class>;-><field>:[Ljava/lang/String;` |

サンプル:

```sh
CLASSPATH=knot.apk app_process -Djava.library.path=lib / app.zipper.knot.mapping.MappingHarness readers apks/<version>.apk 'L<pkg>/<Class>;-><field>:Ljava/lang/String;'
```

出力:

```text
L<pkg>/<Class>;-><field>:Ljava/lang/String; -> [public void <pkg>.<Caller>.<method>(...)]
```

対象フィールドが存在しない場合は `no field` を出力

### `pkganchors`

APK 全体で 1 クラスしか使っていない文字列定数（長さ 4〜200 文字）をパッケージ単位で抽出し、`{ "<package>": { "<string>": "<className>", ... } }` 形式で出力

```text
pkganchors apks/<version>.apk pkgs.txt anchors.json
```

- `pkgs.txt`: 対象パッケージ名（ドット区切り）を 1 行 1 件で並べたファイル
- `anchors.json`: 出力先 JSON パス
