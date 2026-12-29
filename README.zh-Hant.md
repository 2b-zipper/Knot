# Knot - Xposed module for LINE

[日本語](README.md) | [English](README.en.md) | **繁體中文**

<p>
  <a href="https://github.com/2b-zipper/Knot/releases/latest"><img src="https://img.shields.io/github/v/release/2b-zipper/Knot?sort=semver&style=flat&label=Release&color=2ea44f" alt="Release"></a>
  <a href="https://github.com/2b-zipper/Knot/releases"><img src="https://img.shields.io/github/downloads/2b-zipper/Knot/total?style=flat&label=Downloads&color=2ea44f" alt="Downloads"></a>
  <a href="https://github.com/2b-zipper/Knot/stargazers"><img src="https://img.shields.io/github/stars/2b-zipper/Knot?style=flat&label=Stars&color=2ea44f" alt="Stars"></a>
  <a href="https://github.com/2b-zipper/Knot/blob/main/LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-2ea44f?style=flat" alt="License"></a>
  <a href="https://crowdin.com/project/knot"><img src="https://img.shields.io/badge/Crowdin-Translate-2ea44f?style=flat" alt="Crowdin"></a>
</p>

![Banner](images/banner.png)

Knot是一款開發中的Xposed模組，旨在提升Android版LINE的使用體驗。

> [!IMPORTANT]
> ⚠️本模組由個人以學習為目的所開發，與LY Corporation沒有任何關係。使用本模組可能違反LINE的服務條款，對於因使用本模組而導致的帳號受限、停權、資料遺失等任何不利影響或損害，開發者概不負責。請自行承擔使用風險。

**已驗證的LINE版本**：26.13.0, 26.13.1, 26.14.0, 26.15.0, 26.15.1, 26.16.0, 26.17.0, 26.17.1, 26.18.2, 26.19.0, 26.19.1, 26.19.2, 26.20.0
> 其他版本原則上也能使用，但部分功能可能無法正常運作。

**支援的語言**：日本語, English, 繁體中文

## 螢幕截圖

<p float="left">
  <img src="images/sc_settings.png" width="200" />
  <img src="images/sc_plusmenu.png" width="200" />
  <img src="images/sc_talk.png" width="200" />
</p>
<p float="left">
  <img src="images/sc_readhistory.png" width="200" />
  <img src="images/sc_unsend.png" width="200" />
  <img src="images/sc_customfont.png" width="200" />
</p>

## 功能列表

展開各分類即可查看所有功能與說明。完整列表亦可於[knot.2ipper.com](https://knot.2ipper.com/#all-features)瀏覽。

<details>
<summary><b>隱私</b>（13）</summary>

| 功能 | 說明 |
| --- | --- |
| 在加號選單中加入「避免已讀」 | 可從聊天分頁右上角的「+」選單開關避免已讀功能。開啟後會一併顯示「傳送後標示已讀」與「表情貼回應後標示已讀」選項。 |
| 記錄已讀記錄 | 記錄誰在何時已讀了訊息。可從聊天畫面上方的書本圖示或訊息的長按選單查看。 |
| 在訊息長按選單中加入「已讀至此」 | 在未讀訊息的長按選單中加入「已讀至此」，可將聊天標示為已讀至所選訊息。 |
| 啟用無痕預覽 | 重新啟用已從LINE Labs移除的無痕預覽功能。※僅支援LINE 26.15.0以上版本。 |
| 聊天列表的長按選單使用舊版顯示 | 在聊天列表長按聊天室時不顯示聊天室預覽，只顯示選單。開啟「啟用無痕預覽」時無效。※僅支援LINE 26.15.0以上版本。 |
| 永久隱藏聊天室 | 收到新訊息時也不會重新顯示已隱藏的聊天室。開啟後，聊天分頁右上角的「+」選單會加入開關，可暫時顯示或隱藏已隱藏的聊天室。顯示期間，可從長按選單點選「解除隱藏」。 |
| 停用訊息收回 | 即使對方收回訊息，訊息仍會保留在你的裝置上。被收回的訊息會顯示圖示，點擊即可查看收回時間。 |
| 延長訊息收回的時間限制 | 僅在收回訊息時，將版本偽裝為收回期限仍為24小時的最後一個版本15.16.2，將1小時的時間限制恢復為24小時。 |
| 記錄訊息編輯記錄 | 訊息被編輯時記錄編輯前的文字，並在已編輯訊息的長按選單中加入「編輯記錄」。 |
| 在預約訊息顯示圖示 | 在預約傳送的訊息時間旁顯示藍色時鐘圖示。點擊可查看預約建立時間。 |
| 在無聲訊息顯示圖示 | 在無聲傳送的訊息時間旁顯示關閉通知圖示。 |
| 在個人檔案中顯示詳細資訊 | 在好友個人檔案畫面右上角加入ⓘ圖示。點擊後會以對話框顯示MID、加入好友、加入我的最愛與個人檔案更新的時間。沒有記錄的項目會顯示「—」。 |
| 防止因進階封鎖移除好友 | 即使對方使用進階封鎖，也會阻擋對方從你的好友名單中消失，並透過通知提醒你。 |

</details>

<details>
<summary><b>聊天</b>（12）</summary>

| 功能 | 說明 |
| --- | --- |
| 啟用靜音訊息 | 重新啟用已從LINE Labs移除的靜音訊息功能。 |
| 提升照片傳送品質 | 略過傳送照片時的自動壓縮與縮放，以最高品質傳送。品質比LINE設定中的「高畫質」更好。 |
| 允許傳送5分鐘以上的影片 | 解除傳送影片時的5分鐘限制，讓你可以傳送較長的影片。 |
| 使用系統相機 | 使用裝置的預設相機應用程式，取代LINE內建的相機。 |
| 將LINE內建相機靜音 | 將LINE內建相機的快門聲設為靜音。使用系統相機時無效。 |
| 依成員搜尋聊天內容 | 點擊搜尋框中的放大鏡圖示，即可選擇成員並只搜尋該使用者的訊息。 |
| 可用1個字搜尋聊天內容 | 將聊天室內搜尋的最少字數從2個字放寬為1個字。 |
| 將搜尋關鍵字輔助嵌入搜尋列 | 移除聊天室內搜尋下方的「Agent i Search Keyword Assist」列，改為以搜尋列中的按鈕切換開關。※僅支援LINE 26.15.0以上版本。 |
| 以LYP Premium使用搜尋關鍵字輔助 | 解除LINE 26.18.2以上版本使用搜尋關鍵字輔助時必須訂閱Agent i+的限制，使其可繼續透過LYP Premium方案使用。 |
| 在聊天時間中顯示秒數 | 在每則訊息旁的時間顯示中加入秒數。（例如12:34 → 12:34:56） |
| 在刪除訊息畫面加入全選按鈕 | 在刪除訊息畫面下方加入可全選或取消全選所有訊息的按鈕。 |
| 以預設瀏覽器開啟連結 | 以系統的預設瀏覽器開啟網址，而非應用程式內建瀏覽器。 |

</details>

<details>
<summary><b>畫面顯示</b>（15）</summary>

| 功能 | 說明 |
| --- | --- |
| 隱藏廣告 | 隱藏顯示於聊天清單上方與主頁畫面等處的廣告。 |
| 隱藏主頁的推薦與動態 | 隱藏主頁畫面（含HOME26）中顯示的推薦內容與動態。 |
| 隱藏主頁的服務清單 | 隱藏主頁畫面中顯示的服務清單。 |
| 變更主頁的版面 | 變更主頁分頁的類型。設為「HOME」即可恢復為傳統主頁。 |
| 隱藏下方分頁 | 隱藏下方列中的指定分頁（新聞／通話、應用程式、購物、錢包、OpenChat）。 |
| 隱藏OpenChat分頁的推薦內容 | 隱藏OpenChat分頁中的橫幅、熱門排行、分類與直播等非聊天內容，只保留已加入的社群。※僅適用於下方列有OpenChat分頁的地區。 |
| 隱藏分頁標籤 | 隱藏下方分頁圖示下的文字。 |
| 擴大分頁的點擊範圍 | 擴大下方分頁的感應範圍，讓分頁更容易點擊。 |
| 隱藏標題列按鈕 | 隱藏聊天分頁右上角的指定按鈕（AI Friends、OpenChat、行事曆、相簿（副裝置用））。 |
| 隱藏Agent i相關按鈕 | 一併隱藏各分頁的「Agent i」按鈕，以及聊天室「+」選單中的「顯示聊天室的Agent i」開關。 |
| 永久隱藏聊天室的Agent i | 永遠隱藏聊天室訊息輸入欄中的Agent i。一般只能隱藏30天，啟用此選項後將不受該設定影響而永久隱藏。 |
| 啟用自訂字型 | 將任意字型檔（.ttf / .otf）套用至整個應用程式。需要重新啟動應用程式才會生效。 |
| 套用AMOLED主題 | 套用AMOLED主題。必須關閉『深色模式時套用「黑色」主題』。選單與對話框也會套用AMOLED的配色。 |
| 套用主題時仍維持深色介面 | 將套用主題時會變成淺色的長按選單與對話框固定為深色，不受『深色模式時套用「黑色」主題』設定影響。啟用「套用AMOLED主題」時已包含此功能，因此無須開啟。 |
| 在副裝置顯示主題項目 | 顯示以副裝置登入時會被LINE隱藏的「主題」項目。※無法開啟主題小舖，請在主要裝置上購買。 |

</details>

<details>
<summary><b>通知與通話</b>（14）</summary>

| 功能 | 說明 |
| --- | --- |
| 表情貼通知 | 通知訊息收到的表情貼。※開啟應用程式時才會送出。若已設為前景服務，即使未開啟LINE也會收到通知。 |
| 表情貼通知對象 | 設定表情貼通知的對象訊息。「所有訊息」會通知所有收到表情貼的訊息，「僅限自己的訊息」只會通知自己傳送的訊息。 |
| 不覆蓋通知 | 不覆蓋先前的通知，最多將7則訊息合併顯示於同一則通知中。 |
| 在通知中顯示媒體預覽 | 在訊息通知中預覽圖片、影片縮圖、貼圖、排列貼圖與表情符號。 |
| 隱藏「關閉通知」按鈕 | 移除LINE通知中顯示的「關閉通知」按鈕。 |
| 在通知中新增「標為已讀」按鈕 | 在訊息通知中新增按鈕，效果等同於聊天列表中的「標為已讀」，可將聊天標為已讀並清除該通知。即使已開啟避免已讀，仍會傳送已讀標記。 |
| FCM Fix | 迴避在非root環境下收不到通知的問題（非root環境下預設啟用）。 |
| FCM Fix Mode | 設定FCM Fix的運作模式。「傳統（維持Legy）」會維持LINE專屬的串流連線來傳送通知，「FIS（偽裝憑證）」會在發行FCM權杖時將簽章偽裝為官方憑證。 |
| 重新註冊FCM權杖 | 在收不到通知時，重新取得LINE的FCM權杖。 |
| 讓LINE常駐為前景服務 | 讓LINE在背景常駐執行。耗電量可能會增加。 |
| 停用對方的來電答鈴 | 撥打電話時，播放預設來電答鈴，而非對方設定的歌曲。 |
| 使用自訂鈴聲 | 將任意音訊檔作為LINE通話的來電鈴聲。 |
| 通話錄音靜音與通知停用 | 在通話錄音時，停用對方的錄音中通知與畫面提示，以及錄音開始和結束時的語音提示。※僅支援LINE 26.16.0以上版本。 |
| 通話中關閉語音通話功能 | 在通話期間自動關閉LINE的「語音通話功能」，並在通話結束後自動恢復。若通話前原本就已關閉，則不會變更。 |

</details>

<details>
<summary><b>備份</b>（3）</summary>

| 功能 | 說明 |
| --- | --- |
| 備份聊天記錄 | 將目前的聊天記錄以ZIP格式備份至指定的本機資料夾。 |
| 還原聊天記錄 | 從本機備份檔（ZIP）還原聊天記錄。目前的記錄將被覆蓋。 |
| Google雲端硬碟備份與Google登入支援（非root環境） | 在非root環境（Morphe MicroG）下可使用LINE內建的Google雲端硬碟聊天記錄備份、還原，以及Google帳戶登入與連動。※無設定項目，常駐啟用。 |

</details>

<details>
<summary><b>系統</b>（3）</summary>

| 功能 | 說明 |
| --- | --- |
| 偽裝官方簽章 | 迴避已修補的LINE中，下載字型或生物辨識連動等功能失敗的問題。 |
| 修正降版後的閃退 | 修正將LINE降回舊版本後無法啟動的問題。由新版本更新過的部分資料（快取等）會被刪除。聊天記錄等主要資料不受影響。 |
| 搖動開啟偵錯選單 | 搖動裝置即可開啟偵錯選單，查看記錄檔與 Hook 狀態。 |

</details>

## 安裝方式

<p>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22app.zipper.knot%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2F2b-zipper%2Fknot%22%2C%22author%22%3A%222b-zipper%22%2C%22name%22%3A%22Knot%22%2C%22overrideSource%22%3A%22GitHub%22%7D"><img src="images/badge_obtainium.png" height="75" alt="Get it on Obtainium"></a>
  &nbsp;&nbsp;
  <a href="https://github.com/2b-zipper/Knot/releases/latest"><img src="images/badge_github.png" height="75" alt="Get it on GitHub"></a>
</p>

### Root環境

1. 安裝與API 102相容的Xposed框架，例如[Vector](https://github.com/JingMatrix/Vector/releases)。
2. 安裝[Knot](https://github.com/2b-zipper/Knot/releases/latest)，並在管理器中啟用模組。
3. 將LINE設為作用域（目標應用程式）。
4. 重新啟動LINE，然後在Knot的模組設定中啟用各項功能。
   * 開啟模組設定的方法：長按主頁分頁右上角的設定按鈕，或從LINE設定中由Knot新增的項目開啟。

### 非Root環境
**！！！安裝前請務必備份聊天記錄！！！**

#### 1. 事前準備
1. 安裝[Fork版的NPatch](https://github.com/Nich87/NPatch)。
2. 安裝[Morphe MicroG](https://github.com/MorpheApp/morphe-microg)。
3. 開啟Morphe MicroG，點擊`忽略最佳化`以停用電池最佳化。接著開啟`手動檢查`項目，並允許畫面上顯示的所有權限。
4. 開啟Morphe MicroG的`帳戶`項目，使用備份聊天記錄時所用的Google帳戶登入。

#### 2. 修補與安裝
5. 開啟NPatch，設定儲存空間存取權限與要使用的資料夾。
6. 從NPatch主畫面的版本清單下載並安裝最新版的Knot。
7. 點擊`開始打包`按鈕，選擇修補方式。
   > 建議選擇`Download and Patch from Cloud Proxy`（從代理伺服器下載並修補）。若要自行從APKMirror等網站下載，建議下載Knot已驗證的版本再進行修補。
8. 選擇LINE的版本或APK後，在`新增打包程式`畫面確認`強制啟用 MicroG 支援`已開啟，再點擊右下角的`開始打包`按鈕開始修補。
9. 修補完成後，點擊右下角的`安裝`按鈕進行安裝。
   > 若已安裝Shizuku，將會自動安裝。

#### 3. 初始設定與還原聊天記錄
10. 啟動LINE並登入，在還原聊天記錄時選擇Google帳戶的畫面中選擇帳戶，即可還原聊天記錄。
11. 點擊LINE主頁上顯示的橫幅，設定Knot要使用的目錄；接著長按主頁右上角的設定按鈕，開啟Knot的模組設定。
12. 在Knot的模組設定中啟用各項功能。
    * 開啟模組設定的方法：長按主頁分頁右上角的設定按鈕，或從LINE設定中由Knot新增的項目開啟。

## 版本類型

<table>
  <tr>
    <td><b>Release（穩定版）</b></td>
    <td>經過充分測試，確認可穩定運作的版本。<br><b>※一般情況下請使用此版本。</b></td>
  </tr>
  <tr>
    <td><b>RC（發布候選版）</b></td>
    <td>正式發布前進行最終確認用的版本。<br>比Beta版穩定，但仍可能殘留問題。</td>
  </tr>
  <tr>
    <td><b>Beta（測試版）</b></td>
    <td>用於測試新功能與錯誤修正的版本。<br>可能含有預期之外的問題。</td>
  </tr>
</table>

## 開發者

- [2b-zipper](https://github.com/2b-zipper)
- [Nich87](https://github.com/Nich87)

## 授權條款

本專案以[GNU GPLv3](LICENSE)授權公開。

依據GPLv3授權條款，你可以自由複製、修改及再散布本專案的程式碼；但若要散布使用或修改了這些程式碼的成果，**必須公開原始碼，並以相同的GPLv3授權條款公開**。禁止在未公開原始碼的情況下，擅自挪用或轉載本專案的程式碼並加以散布。
