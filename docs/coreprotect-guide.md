# CoreProtect から Kansokusha への移行ガイド

CoreProtect で `/co i` や `/co lookup` を使って調査してきた人が、Kansokusha で同じ調査をするための対応表と注意点です。コマンドの正確な構文は [search.md](search.md)、記録されるイベントは [v1-built-in-event-catalog.md](v1-built-in-event-catalog.md) を正とします。

CoreProtect 側のコマンドは [CoreProtect の公式ドキュメント](https://docs.coreprotect.net/commands/) に基づきます。

## 最初に知っておくこと

| 項目 | CoreProtect | Kansokusha |
| --- | --- | --- |
| コマンド | `/co` | `/kansokusha`(別名 `/ka`) |
| 条件の書き方 | `u:Alice t:1d r:10` | `user Alice time 1d radius 10`(キーワードと値を空白で区切る) |
| 複数の値 | `u:Alice,Bob` | キーワードを繰り返す: `user Alice user Bob`(OR として扱われる) |
| ロールバック・復元 | `/co rollback`、`/co restore`、`/co undo` | **ありません**(v1 の対象外) |
| 削除 | `/co purge` | ありません。`config.yml` の `retention` で期限切れを自動処理します |
| 検索範囲 | 1 つのデータベース | そのサーバー(またはプロキシ)自身の DuckDB だけ。他のサーバーのログは検索できません |
| ページ送り | `/co l 2` のようにページ番号を指定 | 結果の末尾にある **[Next] / [Previous]** をクリックします |

**ロールバックは使えません。** Kansokusha は「誰が・いつ・どこで・何をしたか」を調べるためのログです。壊された建物を元に戻す操作は、WorldEdit の `//undo` など、別の手段で行ってください。記録されるのは、ブロックの種類と状態(向きなど)までで、チェストの中身やブロックエンティティの NBT は、ブロックの記録には入りません([イベントカタログ](v1-built-in-event-catalog.md) の `block_break` を参照)。

## 権限

Paper では、Kansokusha の権限ノードのうち、プラグインが宣言していないものは、OP だけが使えます。OP 以外に使わせるには、LuckPerms などで付与してください。

| 用途 | 権限 |
| --- | --- |
| コマンド全体 | `kansokusha.command` |
| 検索 | `kansokusha.command.search` |
| 詳細表示・結果のクリック | `kansokusha.command.event` |
| インスペクター | `kansokusha.command.inspect` |
| 座標へのテレポート | `kansokusha.command.teleport` |
| イベントの種類ごとの閲覧 | `kansokusha.command.search.event.<event-type>`(例: `kansokusha.command.search.event.kansokusha:block_break`) |
| 技術的な詳細(UUID、保存データの全文) | `kansokusha.command.event.debug`(OP でも既定では付きません) |
| データベースの状態確認 | `kansokusha.command.admin.health` |

イベントの種類ごとの権限がないと、その種類の結果は検索にも出ません。ワイルドカードの展開は Kansokusha ではなく、権限プラグインが行います。

## コマンドの対応

| やりたいこと | CoreProtect | Kansokusha |
| --- | --- | --- |
| インスペクターを切り替える | `/co i` | `/ka i`(または `/ka inspect`、`/ka i on`、`/ka i off`) |
| 条件を指定して調べる | `/co lookup ...`(`/co l`) | `/ka search ...` |
| 周囲 5 ブロックを調べる | `/co near` | `/ka search radius 5 time 1h` のように、`radius` を指定します |
| 1 件の詳細を見る | (検索結果をクリック) | 結果をクリック、または `/ka event <event-id>` |
| 記録のある座標へ飛ぶ | — | `/ka teleport <world> <x> <y> <z>`(イベント詳細の座標から開けます) |
| 状態を確認する | `/co status` | `/ka version`、`/ka admin health` |
| 設定を再読み込みする | `/co reload` | ありません。サーバーまたはプロキシを再起動します |
| ロールバック・復元・取り消し | `/co rollback`、`/co restore`、`/co undo` | ありません |
| 古いデータを消す | `/co purge` | ありません(自動) |

`/ka` だけを実行するとコマンド一覧が出ます。条件を付けずに `/ka search` を実行すると、クリックで入力欄に例を入れられる「検索ガイド」が出ます。

## 条件の対応

### `u:` 、`t:` 、`r:` 、`a:` 、`i:` 、`e:`

| CoreProtect | Kansokusha | 違い |
| --- | --- | --- |
| `u:Alice` | `user Alice` | 大文字・小文字は区別しません。同じ名前を複数の UUID が使っていた場合は、最後にログインした UUID が選ばれます。UUID を直接指定するなら `actor-uuid <uuid>` |
| `u:Alice,Bob` | `user Alice user Bob` | コンマ区切りは使えません |
| `u:#tnt`、`u:#creeper` | `actor-kind entity actor-type minecraft:tnt`(または `minecraft:creeper`) | 爆発は `explosion_block_change`、TNT の点火は `tnt_prime` で記録されます。主体が記録されないイベントもあります |
| `t:1d` | `time 1d` | 単位は **`w` `d` `h` `m`** です(**秒 `s` は使えません**)。`time 1w2d6h` のようにつなげて書きます。コンマ区切りと小数(`t:2.5h`)は使えません |
| `t:1h-2h`(範囲) | `time 1h-2h` | 同じ形式です。どちらの順でも書けます |
| (なし) | `time today`、`time yesterday`、`from <日付>`、`to <日付>` | 暦の日で指定できます。`search-time-zone`(`config.yml`)の時刻で解釈します。`time` と `from`/`to` は同時に使えません |
| `r:10` | `radius 10` | 実行した**プレイヤーの現在位置**を中心にした、X/Z の正方形です。Y は制限しません。コンソールと Velocity では使えません |
| `r:#global` | (`radius` を付けない) | 範囲を付けなければ、サーバー全体が対象です |
| `r:#world_the_end` | `world minecraft:the_end` | ワールドは名前空間付きのキーで指定します。補完で確認できます |
| `r:#worldedit` | — | WorldEdit の選択範囲は指定できません。座標が分かっていれば `around <world> <x> <z> <radius>` を使います |
| (なし) | `around <world> <x> <z> <radius>`、`position <world> <x> <y> <z>` | 中心の座標を指定する範囲、ブロック 1 つの指定 |
| `a:block` | `action block` | 下の表を参照 |
| `i:stone,dirt` | `target minecraft:stone target minecraft:dirt` | `include` でも同じです。ブロック、アイテム、エンティティの種類を指定します |
| `e:stone` | `exclude target minecraft:stone` | `exclude <条件>` の形で、どの条件でも除外に使えます(`exclude user Bob`、`exclude action chat` など) |
| `f:text`(メッセージの先頭一致) | `filter text` | チャットとコマンドの本文に対する**部分一致**です(大文字・小文字は区別しません)。空白を含む場合は `"..."` で囲みます |
| `#count` | `count` | 総件数とページ数を表示します。広い範囲では時間がかかることがあります |
| `#preview`、`#summary`、`#verbose`、`#silent` | — | ありません |

異なる条件は AND、同じ条件の繰り返しは OR として扱われます。

### `a:`(アクション)

| CoreProtect | Kansokusha(`action ...`) | 補足 |
| --- | --- | --- |
| `block` / `-block` / `+block` | `block` / `-block` / `+block` | 破壊と設置。そのほか、爆発・延焼・液体・ピストン・成長などは別のイベントとして記録されます |
| `container` | `container` | コンテナの中身の増減(`container_transaction`)、ホッパーなどによる移動・拾得も含みます |
| `+container` / `-container` | — | 入れる・出すの別名はありません。`container_transaction` の詳細に、コンテナ側の増減の符号付きの数が出ます |
| `click` | `block_interaction` | チェスト、ドア、レバー、看板などの右クリック |
| `chat` | `chat` | `filter` で本文を絞れます |
| `command` | `command` | 元のコマンド行がそのまま記録されます |
| `session` | `session` | 参加・退出・キック。プロキシ側の接続も含みます |
| `kill` | `kill`(`entity_death`) | 記録されるのは、プレイヤーが直接倒したものと、村人・名前付き・手懐けた動物・アーマースタンドです。プレイヤーの死亡は `death` |
| `sign` | `sign_change` | 看板の書き換え |
| `item` | `item` | `item_drop` と `item_pickup` |
| `+item` / `-item` | `item_pickup`(拾得)、`item_drop`(投棄) | 向きを区別する別名はなく、イベントの名前で指定します |
| `spawn` | `entity_spawn` | 記録されるのは、操作に近い生成理由だけです |
| `username` | — | 名前の変更は、別のイベントとしては記録されません。参加イベントにユーザー名が残ります |
| `inventory`(`+`/`-`) | — | プレイヤーのインベントリ全体の変更は記録されません(死亡時のスナップショットは `player_death` にあります) |

`action` には、種類の名前(`block_break` など)も指定できます。すべての種類は [references/events.md](skills/kansokusha-search/references/events.md) にあります。`kansokusha:` を省略できます。

## インスペクター

`/co i` と同じ使い方ができます。

1. `/ka i` でオンにします(もう一度実行するとオフです。`on` / `off` でも切り替えられます)。
2. ブロックを**左クリック**すると、そのブロックの座標の履歴が出ます。
3. **右クリック**では、チェスト、ドア、看板などは、そのブロック自身を調べます。それ以外のブロックでは、クリックした面の外側の座標を調べます。
4. **コンテナ**(ダブルチェストを含む)を右クリックすると、中身の増減の履歴が出ます。

違いがいくつかあります。

- インスペクターの間、クリックによるブロックの操作(開く、壊す、置く、使う)はできません。
- 空気へのクリックは、無視されます。
- 状態は、セッションの間だけ保持されます。ログアウトやサーバーの再起動で、オフになります。
- 1 ページは 10 件です。10 件を超えると、`kansokusha.command.search` があれば **[View full history]** が出て、通常の検索に移れます。

## 調べ方の例

| 調べたいこと | CoreProtect | Kansokusha |
| --- | --- | --- |
| Alice が 1 時間以内に壊したブロック | `/co l u:Alice t:1h a:-block` | `/ka search user Alice time 1h action -block` |
| 自分の周囲 20 ブロックの 1 日間のブロック操作 | `/co l t:1d r:20 a:block` | `/ka search radius 20 time 1d action block` |
| この座標の履歴 | (インスペクター) | `/ka search position minecraft:overworld 100 64 -30` |
| ダイヤブロックの設置を、Bob 以外で | `/co l t:1d a:+block i:diamond_block e:Bob`(近い形) | `/ka search action +block target minecraft:diamond_block exclude user Bob time 1d` |
| チェストの出し入れ(座標が分かる) | `/co l t:3d a:container r:3` | `/ka search position minecraft:overworld 100 64 -30 action container time 3d` |
| チャットに「ダイヤ」を含む発言 | `/co l a:chat t:1d f:ダイヤ`(先頭一致) | `/ka search action chat filter ダイヤ time 1d` |
| 昨日のコマンド | `/co l a:command t:1d` | `/ka search action command time yesterday` |
| 古い順に 50 件 | — | `/ka search user Alice order oldest limit 50`(プレイヤーは最大 50 件) |

## 結果の読み方

```text
[2分前] Siroshun09 破壊操作 石 (12,64,-8)
[2分前] Siroshun09 コンテナ増減 土 +64 (-9,120,61)
```

- 行にマウスを載せると、正確な日時、UUID、原因、状態の差分が出ます。
- 行をクリックすると、イベントの詳細が開きます(`kansokusha.command.event` が必要です)。
- 「操作」は、そのイベントが起きたことを表します。**最終的に成功したとは限りません**(たとえば、ブロックの破壊は、キャンセルされていない破壊の操作です)。意味と保証範囲は [イベントカタログ](v1-built-in-event-catalog.md) を参照してください。
- コンソールでは、ホバーが使えないので、結果にイベント ID が出ます。`/ka event <event-id>` で詳細を開けます。

## 運用上の注意

- **保持期間:** イベントの種類ごとに、`config.yml` の `retention` で決まります。期限切れのイベントは削除されます。`archive: true` のポリシーのものは、削除されずに Parquet ファイルへ退避されます。退避したファイルは、Kansokusha では検索できません。
- **データベースの大きさ:** `/ka admin health` で、件数とファイルの大きさを確認できます。イベントの種類ごとの内訳は `/ka admin health stored`、日ごとの推移は `/ka admin health daily [event-type]` です。
- **CoreProtect のデータ:** このリポジトリには、CoreProtect のデータを取り込む機能も、CoreProtect API との互換性もありません([initial-requirements.md](initial-requirements.md) で対象外としています)。過去のログは、CoreProtect 側に残して参照してください。
- **既定の結果件数:** プレイヤーは 10 件(最大 50 件)、コンソールは 50 件(最大 1000 件)です。`limit <件数>` で変えられます。
