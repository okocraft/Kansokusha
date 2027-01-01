# CoreProtect から Kansokusha への移行ガイド

CoreProtect で `/co i` や `/co lookup` を使ってきた人向けに、Kansokusha での調べ方をまとめた資料です。

- コマンドの詳しい仕様は [search.md](search.md)(英語)にあります。
- 記録されるイベントの詳細は [イベントカタログ](v1-built-in-event-catalog.md)(一部が日本語)にあります。
- CoreProtect 側のコマンドは、[公式ドキュメント](https://docs.coreprotect.net/commands/)をもとにしています。

## 最初に知っておくこと

Kansokusha は、「誰が、いつ、どこで、何をしたか」を調べるためのログです。CoreProtect と比べて、次の 4 点が違います。

1. **ロールバックはできません。** `/co rollback`、`/co restore`、`/co undo`、`/co purge` に当たるコマンドはありません。建築を元に戻すときは、WorldEdit の `//undo` やバックアップを使ってください。古いログは、設定した保持期間が過ぎると自動で処理されます。
2. **条件の書き方が違います。** `u:Alice t:1d` ではなく、`user Alice time 1d` のように、名前と値を空白で区切ります。
3. **検索できるのは、そのサーバー自身のログだけです。** 別のサーバーのログは検索できません。
4. **ページは、結果の下のリンクで切り替えます。** `/co l 2` のようにページ番号は指定できません。[前へ] と [次へ] をクリックしてください。

コマンドは `/kansokusha` で、短い別名は `/ka` です(Velocity では `/vka` です。他のプラグインと名前が重なる場合は、登録されません)。`/ka` だけを実行すると、使えるコマンドの一覧が出ます。

## まず試してみる

よく使う調べ方を、CoreProtect のコマンドと並べます。

| 調べたいこと | CoreProtect | Kansokusha |
| --- | --- | --- |
| Alice が 1 時間以内に壊したブロック | `/co l u:Alice t:1h a:-block` | `/ka search user Alice time 1h action -block` |
| 自分の周囲 20 ブロックの、1 日間のブロック操作 | `/co l t:1d r:20 a:block` | `/ka search radius 20 time 1d action block` |
| 1 つのブロックの履歴 | `/co i` で調べる | `/ka i` で調べる、または `/ka search position minecraft:overworld 100 64 -30` |
| チェストの出し入れ | `/co l t:3d a:container r:3` | `/ka search position minecraft:overworld 100 64 -30 action container time 3d` |
| 「ダイヤ」を含むチャット | `/co l a:chat t:1d f:ダイヤ` | `/ka search action chat filter ダイヤ time 1d` |
| 昨日に実行されたコマンド | `/co l a:command t:1d` | `/ka search action command time yesterday` |
| Bob 以外が置いたダイヤブロック | `/co l t:1d a:+block i:diamond_block` に近い形 | `/ka search action +block target minecraft:diamond_block exclude user Bob time 1d` |

結果の行をクリックすると、そのイベントの詳細が開きます。ゲーム内では、新しい順に 10 件ずつ表示されます。

## コマンドの対応

| CoreProtect | Kansokusha | 補足 |
| --- | --- | --- |
| `/co i` | `/ka i` | 切り替え。`/ka i on` と `/ka i off` も使えます |
| `/co lookup`(`/co l`) | `/ka search ...` | 条件なしで実行すると、例を並べた検索ガイドが出ます |
| `/co near` | `/ka search radius 5 time 1h` など | 同じ動作の別名ではありません。`radius` を自分で指定します |
| (結果をクリック) | `/ka event <イベント ID>` | 結果の行をクリックしても開けます |
| なし | `/ka teleport <ワールド> <x> <y> <z>` | 記録された座標へ移動します。イベントの詳細にある座標から開けます |
| `/co status` | `/ka version`、`/ka admin health` | データベースの状態は `admin health` で確認できます |
| `/co reload` | なし | 設定を変えたら、サーバーを再起動します |
| `/co rollback`、`restore`、`undo`、`purge` | なし | 上の「最初に知っておくこと」を参照してください |

## 条件の対応

Kansokusha では、違う種類の条件を並べると「かつ」(AND)、同じ条件を繰り返すと「または」(OR)になります。

### 誰が(`u:`)

| CoreProtect | Kansokusha | 補足 |
| --- | --- | --- |
| `u:Alice` | `user Alice` | 大文字と小文字は区別しません |
| `u:Alice,Bob` | `user Alice user Bob` | コンマ区切りは使えません。条件を繰り返します |
| なし | `actor-uuid <UUID>` | UUID を直接指定します |
| `u:#tnt`、`u:#creeper` | `actor-kind entity actor-type minecraft:tnt` | 爆発した TNT やクリーパーの記録を探します。主体が記録されないイベントもあります |
| `u:#fire`、`u:#explosion` | なし | 同じ指定はありません。`action block_ignite`、`action explosion_block_change` などで探します |

同じ名前を複数の UUID が使っていた場合は、最後にログインした UUID が選ばれます。

### いつ(`t:`)

| CoreProtect | Kansokusha | 補足 |
| --- | --- | --- |
| `t:1d` | `time 1d` | 単位は `w`、`d`、`h`、`m` の 4 つです |
| `t:1h-2h` | `time 1h-2h` | 1 時間前から 2 時間前までの範囲です |
| `t:5d2h` | `time 5d2h` | 複数の単位は、そのままつなげます |
| なし | `time today`、`time yesterday` | 今日と昨日を指定します |
| なし | `from <日付>`、`to <日付>` | 日付を直接指定します。`time` とは同時に使えません |

`time` では、秒(`s`)、小数(`2.5h`)、コンマ区切り(`2w,5d`)は使えません。`today` などの日付は、`config.yml` の `search-time-zone` の時刻で解釈されます。

### どこで(`r:`)

| CoreProtect | Kansokusha | 補足 |
| --- | --- | --- |
| `r:10` | `radius 10` | コマンドを実行したプレイヤーの現在位置が中心です。X と Z の正方形で、高さは制限しません |
| `r:#global` | (条件を付けない) | 範囲を指定しなければ、サーバー全体が対象です |
| `r:#world_the_end` | `world minecraft:the_end` | ワールドは名前ではなく、名前空間付きのキーで指定します。メインのワールドは `minecraft:overworld` です。補完で確認できます |
| `r:#worldedit` | なし | WorldEdit の選択範囲は使えません |
| なし | `around <ワールド> <x> <z> <半径>` | 中心の座標を自分で指定します |
| なし | `position <ワールド> <x> <y> <z>` | ブロック 1 つを指定します |

`radius` は、ゲーム内の Paper のプレイヤーだけが使えます。コンソールと Velocity では、`around` か `position` を使ってください。

### 何を(`a:`)

| CoreProtect | Kansokusha(`action ...`) | 補足 |
| --- | --- | --- |
| `block`、`-block`、`+block` | `block`、`-block`、`+block` | 破壊と設置です。爆発、延焼、液体、ピストン、成長などは、別のイベントとして記録されます |
| `container` | `container` | コンテナの中身の増減のほか、ホッパーなどによる移動も含みます |
| `+container`、`-container` | なし | 入れた・出したの区別はありません。イベントの詳細に、コンテナ側の増減が符号付きで出ます |
| `click` | `block_interaction` | チェスト、ドア、レバー、看板などの右クリックです |
| `chat` | `chat` | |
| `command` | `command` | 入力されたコマンドが、そのまま記録されます |
| `session` | `session` | 参加、退出、キックです。プロキシ側の接続も含みます |
| `+session`、`-session` | `paper_join`、`paper_quit` | 参加と退出を、イベント名で区別します |
| `kill` | `kill` | プレイヤーが直接倒した相手と、村人、名前を付けたエンティティ、手懐けた動物、アーマースタンドが対象です |
| なし | `death` | プレイヤーの死亡です |
| `sign` | `sign_change` | 看板の書き換えです |
| `item`、`+item`、`-item` | `item`、`item_pickup`、`item_drop` | 拾ったときと捨てたときを、名前で区別します |
| `spawn` | `entity_spawn` | 自然なスポーンは記録されず、操作に近い理由の生成だけが記録されます。プレイヤーが置いたアーマースタンドやボートなどは、`entity_place` です |
| `username` | なし | 名前の変更は、別のイベントにはなりません。参加イベントにユーザー名が残ります |
| `inventory`、`+inventory`、`-inventory` | なし | インベントリ全体の変更は記録されません。死亡時の持ち物は `death` に残ります |

`action` には、`block_break` のようなイベント名も指定できます。イベント名の一覧は、[イベントの種類の一覧](skills/kansokusha-search/references/events.md)(英語)にあります。

### ブロックやアイテムの指定、除外、絞り込み

| CoreProtect | Kansokusha | 補足 |
| --- | --- | --- |
| `i:stone,dirt` | `target minecraft:stone target minecraft:dirt` | ブロック、アイテム、エンティティの種類を指定します。`include` でも同じです |
| `e:stone` | `exclude target minecraft:stone` | `exclude` は、どの条件の前にも付けられます。たとえば `exclude user Bob` のように使います |
| `f:text` | `filter text` | チャットとコマンドの本文を探します。`f:` は先頭の一致ですが、`filter` は途中に含まれていても一致します。大文字と小文字は区別しません。空白を含む場合は `"..."` で囲みます。看板の文字は、検索できません |
| `#count` | `count` | 総件数とページ数を表示します。範囲が広いと時間がかかります。閲覧できないイベントの種類を含む場合は、総件数が出ません |
| `#preview`、`#summary`、`#verbose`、`#silent` | なし | |


## 調査モード(インスペクター)

`/ka i` で調査モードを切り替えます。`/co i` とほぼ同じ使い方です。

- ブロックを**左クリック**すると、そのブロックの履歴が出ます。
- **右クリック**では、チェスト、ドア、看板などは、そのブロック自身を調べます。それ以外のブロックでは、クリックした面の外側の位置を調べます。
- **コンテナ**(ダブルチェストを含む)を右クリックすると、中身の増減の履歴が出ます。
- 履歴は 10 件ずつ表示され、[前へ] と [次へ] で切り替えます。10 件を超える場合は、**[すべての履歴を表示]** から、通常の検索に移れます。

CoreProtect と違う点は、次のとおりです。

- 調査モードの間は、クリックしてもブロックを開けたり、壊したり、置いたりできません。
- 空中へのクリックは、無視されます。
- 調査モードは、ログアウトやサーバーの再起動で、オフに戻ります。

## 結果の読み方

```text
[2分前] - Siroshun09 石 (12,64,-8)
```

1 行には、時刻、主体(操作した人や物)、対象、必要に応じて座標が並びます。時刻の次の印は、操作の種類を表します。`-` は取り除く操作(破壊など)、`+` は置く操作(設置など)です。印や並びは、イベントの種類によって異なります。

検索の条件が 1 つの座標やワールドに絞られているときは、座標が行から省かれ、見出しにまとめて表示されます。

- 行にマウスを載せると、正確な日時、UUID、原因、状態の差分が出ます。
- 行をクリックすると、イベントの詳細が開きます。
- コンソールではホバーが使えないので、結果の行にイベント ID が出ます。`/ka event <イベント ID>` で詳細を開けます。

イベントは、**その操作が行われた**ことを表します。最終的に成功したとは限りません。たとえば破壊のイベントは、他のプラグインにキャンセルされなかった破壊の操作を指します。各イベントが何を保証するかは、[イベントカタログ](v1-built-in-event-catalog.md) にあります。

コンテナの増減は、コンテナ側の増減です。プレイヤーの持ち物の変化や、アイテムの行き先は分かりません。

## 権限

Paper では、プラグインが宣言していない権限は、OP だけが使えます。OP 以外に使わせるときは、LuckPerms などで権限を付与してください。Velocity の扱いは、この資料では確認していません。

| できること | 権限 |
| --- | --- |
| コマンド全体 | `kansokusha.command` |
| バージョンの表示 | `kansokusha.command.version` |
| 検索 | `kansokusha.command.search` |
| イベントの詳細、結果のクリック | `kansokusha.command.event` |
| 調査モード | `kansokusha.command.inspect` |
| 記録された座標へのテレポート | `kansokusha.command.teleport` |
| イベントの種類ごとの閲覧 | `kansokusha.command.search.event.<イベントの種類>` |
| データベースの状態の確認 | `kansokusha.command.admin.health` |
| UUID や保存データの全文の表示 | `kansokusha.command.event.debug` |

- イベントの種類ごとの権限は、たとえば `kansokusha.command.search.event.kansokusha:block_break` のように書きます。この権限がない種類は、検索結果に出ません。
- `kansokusha.command.event.debug` は、OP でも初期状態では付きません。必要な人に、明示的に付与してください。
- ワイルドカードは、Kansokusha ではなく、権限プラグインが展開します。

## 運用で気を付けること

- **保持期間:** イベントの種類ごとに、`config.yml` の `retention` で決まります。初期設定では、ブロックやアイテムの操作など(`audit`)は 180 日、チャットと参加・退出は 30 日です。自然現象や自動化の細かいイベント(`short`)は **7 日**しか残りません。対象は、延焼、自然なブロックの変化、液体の流れ、ホッパーなどによるコンテナの移動、ディスペンサーなどです。
- **期限が過ぎたイベント:** 初期設定では、1 時間ごとの掃除で削除されます。`archive: true` の設定があるもの(初期設定の `audit` など)は、削除されずに Parquet ファイルへアーカイブされます。アーカイブしたファイルは、Kansokusha では検索できません。
- **データベースの大きさ:** `/ka admin health` で、件数とファイルの大きさを確認できます。種類ごとの内訳は `/ka admin health stored`、日ごとの増え方は `/ka admin health daily` で分かります。
- **結果の件数:** プレイヤーの既定は 10 件で、最大 50 件です。コンソールの既定は 50 件で、最大 1000 件です。`limit <件数>` で変えられます。
- **CoreProtect のデータ:** Kansokusha には、CoreProtect のデータを取り込む機能がありません。CoreProtect API との互換性も、目的にしていません([initial-requirements.md](initial-requirements.md))。過去のログは、CoreProtect 側に残して、調べてください。
