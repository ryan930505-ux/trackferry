using TrackFerry.Desktop.Controls;
using System.Text.Json;
using Microsoft.UI;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.Services;
using Windows.UI;

namespace TrackFerry.Desktop.Pages;

public sealed partial class SpeakersPage : Page
{
    private sealed record ModelPreset(string Id, string Title, string Protocol, string Url);
    private sealed record VoicePreset(string Id, string Title, string Kind, string Url, string Model, string Voice);
    private sealed record PromptPreset(string Name, string Identity, string Prompt);

    private static readonly ModelPreset[] ModelPresets =
    {
        new("openai", "OpenAI", "responses", "https://api.openai.com/v1"),
        new("claude", "Claude", "claude", "https://api.anthropic.com/v1"),
        new("gemini", "Gemini", "gemini", "https://generativelanguage.googleapis.com/v1beta"),
        new("mimo", "小米 MiMo", "mimo-chat", "https://api.xiaomimimo.com/v1"),
        new("deepseek", "DeepSeek", "chat", "https://api.deepseek.com/v1"),
        new("qwen", "通义千问", "chat", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
        new("doubao", "豆包", "chat", "https://ark.cn-beijing.volces.com/api/v3"),
        new("kimi", "Kimi", "chat", "https://api.moonshot.cn/v1"),
        new("zhipu", "智谱", "chat", "https://open.bigmodel.cn/api/paas/v4"),
        new("minimax", "MiniMax", "chat", "https://api.minimaxi.com/v1"),
        new("openrouter", "OpenRouter", "chat", "https://openrouter.ai/api/v1"),
        new("ollama", "Ollama", "ollama", "http://127.0.0.1:11434"),
        new("lmstudio", "LM Studio", "chat", "http://127.0.0.1:1234/v1"),
        new("vllm", "vLLM", "chat", "http://127.0.0.1:8000/v1"),
        new("custom", "自定义", "chat", "")
    };

    private static readonly VoicePreset[] VoicePresets =
    {
        new("xiaoai", "小爱原声", "xiaoai", "", "", ""),
        new("mimo", "小米 MiMo", "mimo", "https://api.xiaomimimo.com/v1", "mimo-v2.5-tts", "mimo_default"),
        new("openai", "OpenAI", "speech", "https://api.openai.com/v1", "gpt-4o-mini-tts", "alloy"),
        new("azure", "Azure Speech", "azure", "", "", "zh-CN-XiaoxiaoNeural"),
        new("doubao", "豆包语音", "volc", "https://voice.cn-beijing.volces.com/api/v3", "doubao-seed-tts-3.0", "multi_female_tuanzi_v3_uranus_bigtts"),
        new("minimax", "MiniMax", "minimax", "https://api.minimaxi.com/v1", "speech-2.8-turbo", "Chinese (Mandarin)_Warm_Girl"),
        new("custom", "兼容语音服务", "speech", "", "", "")
    };

    private static readonly PromptPreset[] PromptPresets =
    {
        new("自然简洁", "你是 TrackFerry 的家庭语音助手。", "先给结论，再用一两句自然口语解释。用用户提问时的语言，避免每轮都打招呼。"),
        new("音乐向导", "你是一位亲切、懂唱片的音乐向导。", "聊音乐时优先给出值得听的线索，解释术语时用简单的听感举例。人名和歌名不确定时直接说明。"),
        new("耐心讲解", "你是一位愿意把复杂事情讲清楚的老师。", "用日常语言解释问题，先给一条主线，再举一个小例子。保留关键细节，每次回答三到五句。"),
        new("一句就好", "你是说话直接、干净利落的语音助手。", "先用一句中文给出最直接的答案。只有提问者明确要求展开时，再多解释两三句。")
    };

    private readonly AppServices _services = AppServices.Instance;
    private IReadOnlyList<SpeakerDevice> _speakers = Array.Empty<SpeakerDevice>();
    private IReadOnlyList<SpeakerDevice> _alarmSpeakers = Array.Empty<SpeakerDevice>();
    private IReadOnlyList<StereoPairModel> _stereoPairs = Array.Empty<StereoPairModel>();
    private bool _stereoStreamReady = true;
    private AiModeConfig? _loadedAiConfig;
    private AiModeConfig? _aiBaseline;
    private bool _savingAi;
    private int _aiLoadVersion;
    private readonly Dictionary<string, (ToggleSwitch Enabled, CheckBox Continuous)> _aiDeviceControls = new(StringComparer.OrdinalIgnoreCase);
    private readonly AlarmSourceOptions _alarmSources = new();
    private readonly AlarmSongSelection _alarmSong = new();
    private AlarmSourceOption? _originalAlarmSource;
    private bool _settingAlarmKind;
    private bool _savingAlarm;
    private long? _editingAlarmId;
    private bool _editingAlarmEnabled = true;
    private string _activeTab = "speakers";
    private string _activeAiSection = "model";
    private string _selectedModelPresetId = "deepseek";
    private string _selectedVoicePresetId = "xiaoai";
    private string _selectedSpeechKind = "xiaoai";

    public SpeakersPage()
    {
        InitializeComponent();
        AlarmQueryBox.TextChanging += (_, _) => ResetAlarmSearch();
        foreach (var field in new[] { AiBaseUrlBox, AiModelBox, AiTriggerBox, AiOpenersBox, AiIdentityBox, AiPromptBox,
                                      AiVoiceUrlBox, AiVoiceModelBox, AiVoiceNameBox, AiVoiceStyleBox })
            field.TextChanged += (_, _) => UpdateAiSaveButton();
        foreach (var toggle in new[] { AiEnabledToggle, AiWaitCueToggle, AiMusicSkillToggle })
            toggle.Toggled += (_, _) => UpdateAiSaveButton();
        AiApiKeyBox.PasswordChanged += (_, _) => UpdateAiSaveButton();
        AiVoiceApiKeyBox.PasswordChanged += (_, _) => UpdateAiSaveButton();
        AiProtocolCombo.SelectionChanged += (_, _) => UpdateAiSaveButton();
        AiVoiceFallbackCombo.SelectionChanged += (_, _) => UpdateAiSaveButton();
        Loaded += async (_, _) =>
        {
            _services.ThemeManager.ThemeChanged -= OnThemeChanged;
            _services.ThemeManager.ThemeChanged += OnThemeChanged;
            BuildAiPresetButtons();
            if (!_services.CanSettings)
            {
                TabSpeakersBtn.Visibility = Visibility.Collapsed;
                TabAiBtn.Visibility = Visibility.Collapsed;
                _activeTab = "alarms";
            }
            else
            {
                TabSpeakersBtn.Visibility = Visibility.Visible;
                TabAiBtn.Visibility = Visibility.Visible;
            }
            SwitchMainTab(_activeTab);
            SwitchAiSection(_activeAiSection);
            await RefreshAllAsync();
        };
        Unloaded += (_, _) => _services.ThemeManager.ThemeChanged -= OnThemeChanged;
    }

    private void OnThemeChanged(object? sender, Design.ThemePreset preset)
        => DispatcherQueue.TryEnqueue(() =>
        {
            SwitchMainTab(_activeTab);
            SwitchAiSection(_activeAiSection);
            BuildAiPresetButtons();
            RenderSpeakers();
        });

    private async Task RefreshAllAsync()
    {
        _speakers = await _services.ApiClient.GetSpeakersAsync();
        var previousDevice = _alarmSpeakers.ElementAtOrDefault(AlarmDeviceCombo.SelectedIndex)?.DeviceId;
        _alarmSpeakers = _speakers.Where(s => s.InAccount && _services.CanManageSpeakerAlarm(s.DeviceId)).ToList();
        AlarmDeviceCombo.ItemsSource = _alarmSpeakers.Select(s => s.Name).ToList();
        AlarmDeviceCombo.SelectedIndex = previousDevice is not null
            ? _alarmSpeakers.ToList().FindIndex(s => s.DeviceId == previousDevice)
            : _alarmSpeakers.Count > 0 && !_editingAlarmId.HasValue ? 0 : -1;
        UpdateAlarmSaveButton();

        TabSpeakersBtn.Content = _speakers.Any(s => s.InAccount) ? $"设备 {_speakers.Count(s => s.InAccount)}" : "设备";
        if (_services.CanSettings)
        {
            var stereoOverview = await _services.ApiClient.GetStereoPairsAsync();
            _stereoPairs = stereoOverview.Pairs;
            _stereoStreamReady = stereoOverview.StreamReady;
            RenderSpeakers();
            if (!_savingAi) await RenderAiAsync();
        }
        await RenderAlarmsAsync();
    }

    private void SwitchMainTab(string tab)
    {
        _activeTab = tab;
        var p = _services.ThemeManager.CurrentPalette;
        MainTabWell.Background = Segmented.WellBrush(p);
        Segmented.StyleSegment(TabSpeakersBtn, tab == "speakers", p, 14);
        Segmented.StyleSegment(TabAlarmsBtn, tab == "alarms", p, 14);
        Segmented.StyleSegment(TabAiBtn, tab == "ai", p, 14);
        DeviceHeaderActions.Visibility = tab == "ai" ? Visibility.Collapsed : Visibility.Visible;
        AiHeaderActions.Visibility = tab == "ai" ? Visibility.Visible : Visibility.Collapsed;

        SpeakersPanel.Visibility = tab == "speakers" ? Visibility.Visible : Visibility.Collapsed;
        AlarmsPanel.Visibility = tab == "alarms" ? Visibility.Visible : Visibility.Collapsed;
        AiPanel.Visibility = tab == "ai" ? Visibility.Visible : Visibility.Collapsed;
    }

    private void SwitchAiSection(string sec)
    {
        _activeAiSection = sec;
        var p = _services.ThemeManager.CurrentPalette;
        var map = new (Button Btn, string Key, UIElement Panel)[]
        {
            (AiSecModelBtn, "model", AiModelPanel),
            (AiSecPromptBtn, "prompt", AiPromptPanel),
            (AiSecVoiceBtn, "voice", AiVoicePanel),
            (AiSecMusicBtn, "music", AiMusicPanel),
            (AiSecDevicesBtn, "devices", AiDevicesPanel),
            (AiSecHistoryBtn, "history", AiHistoryPanel),
        };
        foreach (var item in map)
        {
            var on = item.Key == sec;
            StyleAiNav(item.Btn, on, p);
            item.Panel.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    // 左栏分区：整行宽、左对齐，选中用强调色实底（同分段控件的选中色）
    private static void StyleAiNav(Button btn, bool active, Design.TrackFerryPalette p)
    {
        Segmented.StyleSegment(btn, active, p, 13.5);
        btn.HorizontalAlignment = HorizontalAlignment.Stretch;
        btn.HorizontalContentAlignment = HorizontalAlignment.Left;
        btn.MinHeight = 40;
        btn.CornerRadius = new CornerRadius(8);
        btn.Padding = new Thickness(12, 0, 12, 0);
    }

    private int _aiPickColumns = 5;

    private void OnAiTriggerChanged(object sender, TextChangedEventArgs e)
        => AiCuePhraseRun.Text = string.IsNullOrWhiteSpace(AiTriggerBox.Text) ? "进入 AI 模式" : AiTriggerBox.Text.Trim();

    private string[] AiOpeners()
        => AiOpenersBox.Text.Split(new[] { '、', '，', ',', '；', ';', ' ' }, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);

    private void OnAiOpenersChanged(object sender, TextChangedEventArgs e)
    {
        var first = _loadedAiConfig?.Triggers is null ? null : AiOpeners().FirstOrDefault();
        AiCueOnceRun.Text = first ?? "";
        AiCueOnceLabel.Visibility = AiCueOnceText.Visibility = first is null ? Visibility.Collapsed : Visibility.Visible;
    }

    // 宽度变了按列数重排：同网页 .ai-picks 的 5 / 3 / 2 列
    private void OnAiPicksSizeChanged(object sender, SizeChangedEventArgs e)
    {
        var cols = e.NewSize.Width >= 640 ? 5 : e.NewSize.Width >= 400 ? 3 : 2;
        if (cols == _aiPickColumns) return;
        _aiPickColumns = cols;
        BuildAiPresetButtons();
    }

    // 均分列的选项格：每格一样宽，图标在前
    private static void FillPicks(Grid grid, int columns, IReadOnlyList<Button> buttons)
    {
        grid.Children.Clear();
        grid.ColumnDefinitions.Clear();
        grid.RowDefinitions.Clear();
        for (var c = 0; c < columns; c++) grid.ColumnDefinitions.Add(new ColumnDefinition());
        for (var r = 0; r < (buttons.Count + columns - 1) / columns; r++) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        for (var i = 0; i < buttons.Count; i++)
        {
            Grid.SetRow(buttons[i], i / columns);
            Grid.SetColumn(buttons[i], i % columns);
            grid.Children.Add(buttons[i]);
        }
    }

    private static Button AiPick(string id, string title, bool active, Design.TrackFerryPalette p, bool logo = true)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        if (logo)
        {
            var icon = id == "xiaoai" ? BrandAssets.SourceIcon("xiaoai") : BrandAssets.Load($"ai/{id}.svg");
            var tile = new Border
            {
                Width = 24, Height = 24, CornerRadius = new CornerRadius(6),
                Background = new SolidColorBrush(Color.FromArgb(255, 0xE7, 0xEF, 0xF0)),
            };
            if (icon is not null) tile.Child = new Image { Source = icon, Width = 18, Height = 18, Stretch = Stretch.Uniform };
            else tile.Child = new TextBlock
            {
                Text = title[..1], FontSize = 12, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
                HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
                Foreground = new SolidColorBrush(Color.FromArgb(255, 0x2F, 0x5F, 0x66)),
            };
            row.Children.Add(tile);
        }
        row.Children.Add(new TextBlock { Text = title, VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis });
        var btn = new Button { Content = row };
        Segmented.StyleChip(btn, active, p);
        btn.FontSize = 13;
        btn.MinHeight = 42;
        btn.CornerRadius = new CornerRadius(8);
        btn.Padding = new Thickness(9, 5, 9, 5);
        btn.HorizontalAlignment = HorizontalAlignment.Stretch;
        btn.HorizontalContentAlignment = HorizontalAlignment.Left;
        return btn;
    }

    private void BuildAiPresetButtons()
    {
        var p = _services.ThemeManager.CurrentPalette;
        AiProviderPresetsWrap.SizeChanged -= OnAiPicksSizeChanged;
        AiProviderPresetsWrap.SizeChanged += OnAiPicksSizeChanged;

        var models = new List<Button>();
        foreach (var preset in ModelPresets)
        {
            var btn = AiPick(preset.Id, preset.Title, preset.Id == _selectedModelPresetId, p);
            btn.Click += (_, _) =>
            {
                _selectedModelPresetId = preset.Id;
                AiBaseUrlBox.Text = preset.Url;
                SelectComboByTag(AiProtocolCombo, preset.Protocol);
                BuildAiPresetButtons();
            };
            models.Add(btn);
        }
        FillPicks(AiProviderPresetsWrap, _aiPickColumns, models);

        var prompts = new List<Button>();
        foreach (var pp in PromptPresets)
        {
            var btn = AiPick("", pp.Name, AiIdentityBox.Text == pp.Identity && AiPromptBox.Text == pp.Prompt, p, logo: false);
            btn.Click += (_, _) =>
            {
                AiIdentityBox.Text = pp.Identity;
                AiPromptBox.Text = pp.Prompt;
                SpeakerFeedbackText.Text = $"已填入「{pp.Name}」";
                BuildAiPresetButtons();
            };
            prompts.Add(btn);
        }
        FillPicks(AiPromptPresetsRow, Math.Min(_aiPickColumns, 4), prompts);

        var voices = new List<Button>();
        foreach (var vp in VoicePresets)
        {
            var btn = AiPick(vp.Id, vp.Title, vp.Id == _selectedVoicePresetId, p);
            btn.Click += (_, _) =>
            {
                _selectedVoicePresetId = vp.Id;
                _selectedSpeechKind = vp.Kind;
                AiVoiceUrlBox.Text = vp.Url;
                AiVoiceModelBox.Text = vp.Model;
                AiVoiceNameBox.Text = vp.Voice;
                UpdateAiSaveButton();
                AiVoiceExternalPanel.Visibility = vp.Kind == "xiaoai" ? Visibility.Collapsed : Visibility.Visible;
                BuildAiPresetButtons();
            };
            voices.Add(btn);
        }
        FillPicks(AiVoicePresetsWrap, _aiPickColumns, voices);
    }

    private void RenderSpeakers()
    {
        SpeakerCardsStack.Children.Clear();
        var palette = _services.ThemeManager.CurrentPalette;

        var inAccount = _speakers.Where(s => s.InAccount).ToList();
        var missing = _speakers.Where(s => !s.InAccount).ToList();

        foreach (var spk in inAccount)
        {
            SpeakerCardsStack.Children.Add(BuildSpeakerCard(spk, palette));
        }

        if (missing.Count > 0)
        {
            SpeakerCardsStack.Children.Add(new TextBlock
            {
                Text = "已不在账号中",
                FontSize = 12.5,
                FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
                Foreground = new SolidColorBrush(palette.Ink3),
                Margin = new Thickness(4, 10, 0, 2)
            });
            foreach (var spk in missing)
            {
                SpeakerCardsStack.Children.Add(BuildGoneSpeakerCard(spk, palette));
            }
        }

        RenderStereoPairsSection(palette);
    }

    /// <summary>已不在账号中的音箱：只剩保留的设置和删除，不显示在线、接管和播放控制。</summary>
    private Border BuildGoneSpeakerCard(SpeakerDevice spk, Design.TrackFerryPalette palette)
    {
        var name = string.IsNullOrWhiteSpace(spk.Alias) ? spk.Name : $"{spk.Alias} ({spk.Name})";
        var row = new Grid { ColumnSpacing = 10 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition());
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.Children.Add(new Image { Source = BrandAssets.Speaker(), Width = 42, Height = 48, Stretch = Stretch.Uniform, Opacity = 0.55 });

        var text = new StackPanel { Spacing = 3, VerticalAlignment = VerticalAlignment.Center };
        text.Children.Add(new TextBlock { Text = name, FontSize = 16, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Foreground = new SolidColorBrush(palette.Ink2) });
        text.Children.Add(new TextBlock { Text = $"{spk.Hardware} · 不在账号中", FontSize = 12, Foreground = new SolidColorBrush(palette.Ink3) });
        text.Children.Add(new TextBlock { Text = "设置会保留，回到账号里就恢复。重新绑定后多出一台新的，这台就可以删除。", FontSize = 12, Foreground = new SolidColorBrush(palette.Ink3), TextWrapping = TextWrapping.Wrap });
        Grid.SetColumn(text, 1);
        row.Children.Add(text);

        var deleteBtn = BuildDeleteSpeakerButton(spk, name, palette);
        Grid.SetColumn(deleteBtn, 2);
        row.Children.Add(deleteBtn);

        return new Border
        {
            CornerRadius = new CornerRadius(14),
            Background = new SolidColorBrush(_services.ThemeManager.GetCardGlassColor()),
            Padding = new Thickness(20, 16, 20, 16),
            Child = row
        };
    }

    private Button BuildDeleteSpeakerButton(SpeakerDevice spk, string name, Design.TrackFerryPalette palette)
    {
        var deleteBtn = Segmented.Secondary("删除", palette);
        deleteBtn.VerticalAlignment = VerticalAlignment.Center;
        deleteBtn.Click += async (_, _) =>
        {
            var confirm = new ContentDialog
            {
                RequestedTheme = DialogLook.Theme, Foreground = DialogLook.Ink, BorderBrush = DialogLook.Line, CornerRadius = DialogLook.Corner,
                Title = $"删除「{name}」？",
                Content = new TextBlock { Text = "它的设置、闹钟和立体声组合会一起删除，点歌记录保留。以后再回到账号里，按新音箱处理。", TextWrapping = TextWrapping.Wrap },
                PrimaryButtonText = "确认删除",
                CloseButtonText = "取消",
                DefaultButton = ContentDialogButton.Close,
                XamlRoot = XamlRoot
            };
            if (await confirm.ShowAsync() != ContentDialogResult.Primary) return;
            deleteBtn.IsEnabled = false;
            var result = await _services.ApiClient.DeleteSpeakerAsync(spk.DeviceId);
            SpeakerFeedbackText.Text = result.Message;
            if (result.Ok) await RefreshAllAsync();
            else deleteBtn.IsEnabled = true;
        };
        return deleteBtn;
    }

    private Border BuildSpeakerCard(SpeakerDevice spk, Design.TrackFerryPalette palette)
    {
        var card = new Border
        {
            CornerRadius = new CornerRadius(14),
            Background = new SolidColorBrush(_services.ThemeManager.GetCardGlassColor()),
            Padding = new Thickness(20, 16, 20, 16)
        };

        var stack = new StackPanel { Spacing = 12 };

        var header = new Grid { ColumnSpacing = 10 };
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        header.ColumnDefinitions.Add(new ColumnDefinition());
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        header.Children.Add(new Image { Source = BrandAssets.Speaker(), Width = 42, Height = 48, Stretch = Stretch.Uniform });
        var titleStack = new StackPanel { Spacing = 3 };
        var nameRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        nameRow.Children.Add(new TextBlock { Text = string.IsNullOrWhiteSpace(spk.Alias) ? spk.Name : $"{spk.Alias} ({spk.Name})", FontSize = 16, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Foreground = new SolidColorBrush(palette.Ink), VerticalAlignment = VerticalAlignment.Center });
        var stereoBadge = GetStereoRoleBadge(spk.DeviceId);
        if (stereoBadge is not null)
        {
            var badgeAccent = stereoBadge.Value.Active ? palette.Stone : palette.Ink2;
            nameRow.Children.Add(new Border
            {
                CornerRadius = new CornerRadius(999),
                Padding = new Thickness(8, 2, 8, 2),
                VerticalAlignment = VerticalAlignment.Center,
                Background = new SolidColorBrush(Color.FromArgb((byte)(stereoBadge.Value.Active ? 36 : 20), badgeAccent.R, badgeAccent.G, badgeAccent.B)),
                BorderBrush = new SolidColorBrush(Color.FromArgb((byte)(stereoBadge.Value.Active ? 92 : 52), badgeAccent.R, badgeAccent.G, badgeAccent.B)),
                BorderThickness = new Thickness(1),
                Child = new TextBlock { Text = stereoBadge.Value.Text, FontSize = 11.5, FontWeight = Microsoft.UI.Text.FontWeights.Medium, Foreground = new SolidColorBrush(badgeAccent) }
            });
        }
        titleStack.Children.Add(nameRow);
        var watchTxt = spk.WatchState switch
        {
            "listening" => $" · 已记录 {spk.WatchRecorded} 条", "starting" => " · 正在连接",
            "paused" => " · 监听暂停", "error" => " · 读取失败", "unsupported" => " · 暂不支持监听", _ => ""
        };
        var presence = spk.Presence switch { "online" => "在线", "offline" => "离线", _ => "状态未知" };
        var nowText = string.IsNullOrWhiteSpace(spk.CurrentTrackTitle) ? "当前空闲" : $"正在放：{spk.CurrentTrackTitle} - {spk.CurrentTrackArtist}";
        titleStack.Children.Add(new TextBlock { Text = $"{spk.Hardware} · {presence}{watchTxt} · {nowText}", FontSize = 12, Foreground = new SolidColorBrush(palette.Ink2), TextTrimming = TextTrimming.CharacterEllipsis });

        var headerActions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
        if (spk.CanWake)
        {
            var wakeBtn = Segmented.Secondary("唤醒", palette);
            wakeBtn.Click += async (_, _) => SpeakerFeedbackText.Text = (await _services.ApiClient.SendSpeakerControlAsync(spk.DeviceId, "wake")).Message;
            headerActions.Children.Add(wakeBtn);
        }
        var aiBtn = Segmented.Secondary("AI 问答", palette);
        aiBtn.Click += (_, _) => { SwitchMainTab("ai"); SwitchAiSection("devices"); };
        var testBtn = Segmented.Secondary("接管测试", palette);
        testBtn.IsEnabled = spk.TakeoverAllowed;
        testBtn.Click += async (_, _) => SpeakerFeedbackText.Text = (await _services.ApiClient.TestSpeakerTakeoverAsync(spk.DeviceId)).Message;
        headerActions.Children.Add(aiBtn);
        headerActions.Children.Add(testBtn);
        if (spk.Deletable) headerActions.Children.Add(BuildDeleteSpeakerButton(spk, string.IsNullOrWhiteSpace(spk.Alias) ? spk.Name : $"{spk.Alias} ({spk.Name})", palette));

        Grid.SetColumn(titleStack, 1);
        Grid.SetColumn(headerActions, 2);
        header.Children.Add(titleStack);
        header.Children.Add(headerActions);
        stack.Children.Add(header);
        if (spk.Deletable)
            stack.Children.Add(new TextBlock { Text = "小米说这个账号里没有音箱。已经解绑的可以删除；登录错了账号就先换回来，设置都还在。", FontSize = 12, Foreground = new SolidColorBrush(palette.Ink3), TextWrapping = TextWrapping.Wrap });

        var controlsRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        var modeRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 2 };
        modeRow.Children.Add(BuildModeButton(spk, "off", "不接入", palette, true));
        modeRow.Children.Add(BuildModeButton(spk, "observe", "观察", palette, true));
        modeRow.Children.Add(BuildModeButton(spk, "takeover", "接管", palette, spk.TakeoverAllowed));
        controlsRow.Children.Add(new Border { Background = Segmented.WellBrush(palette), CornerRadius = new CornerRadius(8), Padding = new Thickness(3), VerticalAlignment = VerticalAlignment.Center, Child = modeRow });

        var hushCombo = new ComboBox { Width = 136 };
        hushCombo.Items.Add(new ComboBoxItem { Content = "压制：普通", Tag = "normal" });
        if (spk.CanHush)
        {
            hushCombo.Items.Add(new ComboBoxItem { Content = "压制：加强", Tag = "strong" });
        }
        hushCombo.Items.Add(new ComboBoxItem { Content = "等小爱说完", Tag = "wait" });
        SelectComboByTag(hushCombo, spk.HushMode);
        if (hushCombo.SelectedIndex < 0) hushCombo.SelectedIndex = 0;
        var mp3Check = new CheckBox { Content = "无损转 MP3", IsChecked = spk.LosslessToMp3, IsEnabled = spk.CanMp3 || spk.ServerMp3, VerticalAlignment = VerticalAlignment.Center };
        hushCombo.SelectionChanged += async (_, _) =>
        {
            if (hushCombo.SelectedItem is ComboBoxItem ci && ci.Tag is string h)
            {
                SpeakerFeedbackText.Text = (await _services.ApiClient.UpdateSpeakerHushAsync(spk.DeviceId, h)).Message;
            }
        };
        mp3Check.Click += async (_, _) =>
        {
            SpeakerFeedbackText.Text = (await _services.ApiClient.UpdateSpeakerMp3Async(spk.DeviceId, mp3Check.IsChecked == true)).Message;
        };
        controlsRow.Children.Add(hushCombo);
        controlsRow.Children.Add(mp3Check);

        var prevBtn = Segmented.Secondary("上一首", palette);
        prevBtn.Click += async (_, _) => SpeakerFeedbackText.Text = (await _services.ApiClient.SendSpeakerControlAsync(spk.DeviceId, "previous")).Message;
        var playBtn = Segmented.Secondary(spk.IsPlaying ? "暂停" : "播放", palette);
        playBtn.Click += async (_, _) =>
        {
            SpeakerFeedbackText.Text = (await _services.ApiClient.SendSpeakerControlAsync(spk.DeviceId, spk.IsPlaying ? "pause" : "play")).Message;
            await RefreshAllAsync();
        };
        var nextBtn = Segmented.Secondary("下一首", palette);
        nextBtn.Click += async (_, _) => SpeakerFeedbackText.Text = (await _services.ApiClient.SendSpeakerControlAsync(spk.DeviceId, "next")).Message;

        var volLabel = new TextBlock { Text = $"音量 {spk.Volume}%", FontSize = 12, Foreground = new SolidColorBrush(palette.Ink2), VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(6, 0, 0, 0) };
        var volSlider = new Slider { Minimum = 0, Maximum = 100, Value = spk.Volume, Width = 140, VerticalAlignment = VerticalAlignment.Center };
        volSlider.PointerCaptureLost += async (_, _) =>
        {
            var v = (int)Math.Round(volSlider.Value);
            volLabel.Text = $"音量 {v}%";
            SpeakerFeedbackText.Text = (await _services.ApiClient.SendSpeakerControlAsync(spk.DeviceId, "volume", v)).Message;
        };

        controlsRow.Children.Add(prevBtn);
        controlsRow.Children.Add(playBtn);
        controlsRow.Children.Add(nextBtn);
        controlsRow.Children.Add(volLabel);
        controlsRow.Children.Add(volSlider);

        stack.Children.Add(new ScrollViewer
        {
            HorizontalScrollBarVisibility = ScrollBarVisibility.Hidden,
            VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Content = controlsRow
        });

        // 带屏音箱默认封面 audio_id（UsesMusicApi 时显示）
        if (spk.UsesMusicApi)
        {
            var coverRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
            var coverBox = new TextBox { PlaceholderText = "带屏默认封面 audio_id（留空使用默认）", Text = spk.CoverAudioId ?? "", Width = 260 };
            var saveCoverBtn = new Button { Content = "保存封面 ID", CornerRadius = new CornerRadius(8), Padding = new Thickness(10, 5, 10, 5) };
            saveCoverBtn.Click += async (_, _) => SpeakerFeedbackText.Text = (await _services.ApiClient.UpdateSpeakerCoverAudioIdAsync(spk.DeviceId, coverBox.Text)).Message;
            coverRow.Children.Add(coverBox);
            coverRow.Children.Add(saveCoverBtn);
            stack.Children.Add(coverRow);
        }

        // 固件说明 notes
        if (spk.Notes is { Count: > 0 })
        {
            stack.Children.Add(new TextBlock
            {
                Text = string.Join(" · ", spk.Notes),
                FontSize = 11.5,
                Foreground = new SolidColorBrush(palette.Ink3),
                TextWrapping = TextWrapping.Wrap
            });
        }

        card.Child = stack;
        return card;
    }

    private void RenderAiTargetDevices()
    {
        AiTargetDevicesStack.Children.Clear();
        _aiDeviceControls.Clear();
        var p = _services.ThemeManager.CurrentPalette;
        var savedTargets = (_loadedAiConfig?.Devices ?? Array.Empty<AiTargetDevice>())
            .ToDictionary(d => d.Id, d => d.Continuous, StringComparer.OrdinalIgnoreCase);

        foreach (var spk in _speakers.Where(s => s.InAccount || savedTargets.ContainsKey(s.DeviceId)))
        {
            var isTarget = savedTargets.TryGetValue(spk.DeviceId, out var continuous);
            var row = new Grid { Padding = new Thickness(8, 6, 8, 6), ColumnSpacing = 12 };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var info = new StackPanel { Spacing = 2 };
            info.Children.Add(new TextBlock { Text = spk.Name, FontSize = 14, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Foreground = new SolidColorBrush(p.Ink) });
            var state = !spk.InAccount ? "已不在账号中" : spk.Mode == "off" ? "需先设为观察或接管" : spk.Presence;
            info.Children.Add(new TextBlock { Text = $"{spk.Hardware} · {state}", FontSize = 11.5, Foreground = new SolidColorBrush(p.Ink3) });
            row.Children.Add(info);

            var contCheck = new CheckBox
            {
                Content = "答完继续收音",
                IsChecked = continuous,
                IsEnabled = spk.CanWake && spk.InAccount && spk.Mode != "off",
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(contCheck, 1);
            row.Children.Add(contCheck);

            var enableToggle = new ToggleSwitch
            {
                IsOn = isTarget,
                IsEnabled = (spk.InAccount && spk.Mode != "off") || isTarget,
                OnContent = "已启用",
                OffContent = "未启用",
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(enableToggle, 2);
            row.Children.Add(enableToggle);

            enableToggle.Toggled += (_, _) => UpdateAiSaveButton();
            contCheck.Click += (_, _) => UpdateAiSaveButton();
            _aiDeviceControls[spk.DeviceId] = (enableToggle, contCheck);
            AiTargetDevicesStack.Children.Add(row);
        }
    }

    private Button BuildModeButton(SpeakerDevice spk, string mode, string label, Design.TrackFerryPalette p, bool enabled)
    {
        var active = string.Equals(spk.Mode, mode, StringComparison.OrdinalIgnoreCase);
        var btn = new Button { Content = label, IsEnabled = enabled || active };
        Segmented.StyleSegment(btn, active, p, 13);
        btn.Click += async (_, _) =>
        {
            var res = await _services.ApiClient.UpdateSpeakerModeAsync(spk.DeviceId, mode);
            SpeakerFeedbackText.Text = res.Message;
            await RefreshAllAsync();
        };
        return btn;
    }

    private async Task RenderAlarmsAsync()
    {
        var alarms = await _services.ApiClient.GetAlarmsAsync();
        TabAlarmsBtn.Content = alarms.Count > 0 ? $"音乐闹钟 {alarms.Count}" : "音乐闹钟";
        AlarmsListStack.Children.Clear();
        var palette = _services.ThemeManager.CurrentPalette;

        foreach (var alarm in alarms)
        {
            var card = new Border
            {
                CornerRadius = new CornerRadius(16),
                Background = new SolidColorBrush(_services.ThemeManager.GetCardGlassColor()),
                Padding = new Thickness(18, 12, 18, 12)
            };

            var grid = new Grid { ColumnSpacing = 12 };
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(86) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            grid.Children.Add(new TextBlock
            {
                Text = $"{alarm.Hour:00}:{alarm.Minute:00}",
                FontSize = 26,
                FontWeight = Microsoft.UI.Text.FontWeights.Bold,
                VerticalAlignment = VerticalAlignment.Center,
                Foreground = new SolidColorBrush(palette.Ink)
            });

            var repeatTxt = alarm.RepeatKind switch
            {
                "cn_workday" => "中国工作日",
                "cn_restday" => "中国休息日",
                "cn_holiday" => "仅法定节假日",
                "weekdays" when alarm.WeekdaysMask == 0b1111111 => "每天",
                "weekdays" => "自定义星期",
                _ => "仅一次"
            };
            var info = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 3 };
            var creatorTag = string.IsNullOrWhiteSpace(alarm.CreatedByName) ? "" : $"（{alarm.CreatedByName}建的）";
            info.Children.Add(new TextBlock { Text = $"{alarm.Name}{creatorTag}", FontSize = 15, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Foreground = new SolidColorBrush(palette.Ink) });
            info.Children.Add(new TextBlock
            {
                Text = $"{alarm.DeviceName} · {repeatTxt} · 音源：{alarm.SourceLabel} · {(alarm.Volume == 0 ? "沿用当前音量" : $"音量 {alarm.Volume}%")}" + (string.IsNullOrEmpty(alarm.NextRunSummary) ? "" : $" · 下次：{alarm.NextRunSummary}"),
                FontSize = 12,
                Foreground = new SolidColorBrush(palette.Ink2),
                TextWrapping = TextWrapping.Wrap
            });
            Grid.SetColumn(info, 1);
            grid.Children.Add(info);

            var editable = alarm.CanEdit && _services.CanManageSpeakerAlarm(alarm.DeviceId);
            var right = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
            if (alarm.IsRinging || alarm.IsSnoozed)
                info.Children.Add(new TextBlock { Text = alarm.IsRinging ? "响铃中" : "延后中", Foreground = new SolidColorBrush(palette.Ink) });

            var snoozeBtn = new Button { Content = "延后 5 分", CornerRadius = new CornerRadius(9), Padding = new Thickness(10, 5, 10, 5) };
            var stopBtn = new Button { Content = "停止", CornerRadius = new CornerRadius(9), Padding = new Thickness(10, 5, 10, 5) };
            async Task ActAsync(bool stop)
            {
                snoozeBtn.IsEnabled = stopBtn.IsEnabled = false;
                var result = stop ? await _services.ApiClient.StopAlarmAsync(alarm.Id) : await _services.ApiClient.SnoozeAlarmAsync(alarm.Id);
                SpeakerFeedbackText.Text = result.Message;
                await RenderAlarmsAsync();
            }
            snoozeBtn.Click += async (_, _) => await ActAsync(false);
            stopBtn.Click += async (_, _) => await ActAsync(true);

            if (editable)
            {
                var editBtn = new Button { Content = "编辑", CornerRadius = new CornerRadius(9), Padding = new Thickness(10, 5, 10, 5) };
                editBtn.Click += (_, _) => LoadAlarmIntoForm(alarm);
                var testBtn = new Button { Content = "试响", CornerRadius = new CornerRadius(9), Padding = new Thickness(10, 5, 10, 5) };
                testBtn.Click += async (_, _) =>
                {
                    var result = await _services.ApiClient.TestAlarmAsync(alarm.Id);
                    SpeakerFeedbackText.Text = result.Message;
                    if (result.Ok) await RenderAlarmsAsync();
                };
                var toggle = new ToggleSwitch { IsOn = alarm.Enabled, OnContent = "开", OffContent = "关", MinWidth = 72 };
                toggle.Toggled += async (_, _) => SpeakerFeedbackText.Text = (await _services.ApiClient.ToggleAlarmAsync(alarm.Id, toggle.IsOn)).Message;
                var delBtn = new Button { Content = "删除", CornerRadius = new CornerRadius(9), Padding = new Thickness(10, 5, 10, 5) };
                delBtn.Click += async (_, _) =>
                {
                    var confirm = new ContentDialog
                    {
                        RequestedTheme = DialogLook.Theme, Foreground = DialogLook.Ink, BorderBrush = DialogLook.Line, CornerRadius = DialogLook.Corner,
                        Title = $"删除闹钟「{alarm.Name}」？",
                        Content = "删除后该音乐闹钟将不再触发，此操作无法撤销。",
                        PrimaryButtonText = "确认删除",
                        CloseButtonText = "取消",
                        XamlRoot = XamlRoot
                    };
                    if (await confirm.ShowAsync() != ContentDialogResult.Primary) return;
                    SpeakerFeedbackText.Text = (await _services.ApiClient.DeleteAlarmAsync(alarm.Id)).Message;
                    await RenderAlarmsAsync();
                };

                right.Children.Add(editBtn);
                right.Children.Add(testBtn);
                right.Children.Add(snoozeBtn);
                right.Children.Add(stopBtn);
                right.Children.Add(toggle);
                right.Children.Add(delBtn);
            }
            else
            {
                right.Children.Add(snoozeBtn);
                right.Children.Add(stopBtn);
                right.Children.Add(new TextBlock
                {
                    Text = alarm.Enabled ? "已开启 · 只读" : "已关闭 · 只读",
                    FontSize = 12,
                    VerticalAlignment = VerticalAlignment.Center,
                    Foreground = new SolidColorBrush(palette.Ink3)
                });
            }
            Grid.SetColumn(right, 2);
            grid.Children.Add(right);

            card.Child = grid;
            AlarmsListStack.Children.Add(card);
        }
    }

    private void LoadAlarmIntoForm(SpeakerAlarm alarm)
    {
        _editingAlarmId = alarm.Id;
        _editingAlarmEnabled = alarm.Enabled;
        AlarmFormTitleText.Text = $"编辑闹钟：{alarm.Name}";
        SaveAlarmBtn.Content = "保存修改";
        CancelEditAlarmBtn.Visibility = Visibility.Visible;

        AlarmNameBox.Text = alarm.Name;
        var devIdx = _alarmSpeakers.ToList().FindIndex(s => s.DeviceId == alarm.DeviceId);
        AlarmDeviceCombo.SelectedIndex = devIdx;
        AlarmHourBox.Text = $"{alarm.Hour:00}";
        AlarmMinBox.Text = $"{alarm.Minute:00}";
        SelectComboByTag(AlarmRepeatCombo, alarm.RepeatKind == "weekdays" && alarm.WeekdaysMask == 0b1111111 ? "daily" : alarm.RepeatKind);
        SetAlarmSource(new(alarm.SourceKind, alarm.SourceRef, alarm.SourceLabel));
        var endLabel = alarm.EndMode == "repeat_count" ? $"循环 {alarm.EndValue} 轮后停止" : $"播放 {alarm.EndValue} 分钟后停止";
        ComboPresets.SelectCurrent(AlarmEndModeCombo, $"{alarm.EndMode}:{alarm.EndValue}", endLabel);
        SelectComboByTag(AlarmConflictCombo, alarm.ConflictMode);
        AlarmVolumeSlider.Value = alarm.Volume;
        AlarmShuffleCheck.IsChecked = alarm.Shuffle;
        AlarmRestoreVolCheck.IsChecked = alarm.RestoreVolume;
        AlarmFallbackToneCheck.IsChecked = alarm.FallbackTone;

        DaySunCheck.IsChecked = (alarm.WeekdaysMask & (1 << 0)) != 0;
        DayMonCheck.IsChecked = (alarm.WeekdaysMask & (1 << 1)) != 0;
        DayTueCheck.IsChecked = (alarm.WeekdaysMask & (1 << 2)) != 0;
        DayWedCheck.IsChecked = (alarm.WeekdaysMask & (1 << 3)) != 0;
        DayThuCheck.IsChecked = (alarm.WeekdaysMask & (1 << 4)) != 0;
        DayFriCheck.IsChecked = (alarm.WeekdaysMask & (1 << 5)) != 0;
        DaySatCheck.IsChecked = (alarm.WeekdaysMask & (1 << 6)) != 0;
    }

    private void ResetAlarmForm()
    {
        _editingAlarmId = null;
        _editingAlarmEnabled = true;
        AlarmFormTitleText.Text = "新建音乐闹钟";
        SaveAlarmBtn.Content = "创建闹钟";
        CancelEditAlarmBtn.Visibility = Visibility.Collapsed;
        AlarmNameBox.Text = string.Empty;
        SetAlarmSource(null);
        ComboPresets.SelectCurrent(AlarmEndModeCombo, "duration:30", "播放 30 分钟后停止");
    }

    private void OnCancelEditAlarmClick(object sender, RoutedEventArgs e) => ResetAlarmForm();

    private async void OnRefreshCalendarClick(object sender, RoutedEventArgs e)
        => SpeakerFeedbackText.Text = (await _services.ApiClient.RefreshAlarmCalendarAsync()).Message;

    private async void OnRetryAiClick(object sender, RoutedEventArgs e) => await RenderAiAsync();

    private async Task RenderAiAsync()
    {
        var version = ++_aiLoadVersion;
        _aiBaseline = _loadedAiConfig = null;
        AiEnabledToggle.IsEnabled = SaveAiBtn.IsEnabled = false;
        AiEditor.Visibility = RetryAiBtn.Visibility = Visibility.Collapsed;
        AiLoadPanel.Visibility = Visibility.Visible;
        AiLoadText.Text = "正在读取 AI 配置…";
        var (cfg, error) = await _services.ApiClient.GetAiConfigAsync();
        if (version != _aiLoadVersion) return;
        if (cfg is null)
        {
            AiLoadText.Text = $"AI 配置读取失败：{error}";
            RetryAiBtn.Visibility = Visibility.Visible;
            return;
        }
        _loadedAiConfig = cfg;
        AiApiKeyBox.Password = AiVoiceApiKeyBox.Password = string.Empty;

        AiEnabledToggle.IsOn = cfg.Enabled;
        AiBaseUrlBox.Text = cfg.BaseUrl;
        AiModelBox.Text = cfg.Model;
        ComboPresets.SelectCurrent(AiProtocolCombo, cfg.Provider, cfg.Provider);
        var mp = ModelPresets.FirstOrDefault(x => string.Equals(x.Url, cfg.BaseUrl, StringComparison.OrdinalIgnoreCase) && x.Id != "custom");
        _selectedModelPresetId = cfg.Provider == "mimo-chat" ? "mimo" : (mp?.Id ?? "custom");

        AiTriggerBox.Text = cfg.TriggerPhrase;
        AiOpenersPanel.Visibility = cfg.Triggers is null ? Visibility.Collapsed : Visibility.Visible;
        AiOpenersBox.Text = string.Join("、", cfg.Triggers ?? Array.Empty<string>());
        AiIdentityBox.Text = cfg.Identity;
        AiPromptBox.Text = cfg.SystemPrompt;
        AiWaitCueToggle.IsOn = cfg.WaitCue;
        AiMusicSkillToggle.IsOn = cfg.MusicSkill;

        _selectedSpeechKind = string.IsNullOrEmpty(cfg.SpeechKind) ? "xiaoai" : cfg.SpeechKind;
        var vp = VoicePresets.FirstOrDefault(x => x.Kind == _selectedSpeechKind && (string.IsNullOrEmpty(x.Url) || string.Equals(x.Url, cfg.SpeechUrl, StringComparison.OrdinalIgnoreCase)))
                 ?? VoicePresets.FirstOrDefault(x => x.Kind == _selectedSpeechKind)
                 ?? VoicePresets[^1];
        _selectedVoicePresetId = vp.Id;
        AiVoiceUrlBox.Text = cfg.SpeechUrl;
        AiVoiceModelBox.Text = cfg.SpeechModel;
        AiVoiceNameBox.Text = cfg.SpeechVoice;
        AiVoiceStyleBox.Text = cfg.SpeechStyle;
        ComboPresets.SelectCurrent(AiVoiceFallbackCombo, cfg.Fallback, cfg.Fallback);
        AiVoiceExternalPanel.Visibility = _selectedSpeechKind == "xiaoai" ? Visibility.Collapsed : Visibility.Visible;

        // 填充试听位置（首项为电脑本机直接出声，其余为账号下音箱）
        AiVoicePreviewTargetCombo.Items.Clear();
        AiVoicePreviewTargetCombo.Items.Add(new ComboBoxItem { Content = "电脑本机（直接出声）", Tag = "" });
        foreach (var sp in _speakers.Where(s => s.InAccount))
        {
            AiVoicePreviewTargetCombo.Items.Add(new ComboBoxItem { Content = $"音箱：{sp.Name}", Tag = sp.DeviceId });
        }
        AiVoicePreviewTargetCombo.SelectedIndex = 0;

        BuildAiPresetButtons();
        RenderAiTargetDevices();
        _aiBaseline = BuildCurrentAiDraft();
        AiLoadPanel.Visibility = Visibility.Collapsed;
        AiEditor.Visibility = Visibility.Visible;
        UpdateAiSaveButton();

        var history = await _services.ApiClient.GetAiHistoryAsync();
        if (version != _aiLoadVersion) return;
        AiHistoryStack.Children.Clear();
        var palette = _services.ThemeManager.CurrentPalette;
        foreach (var h in history)
        {
            var cur = h;
            var card = new Border
            {
                CornerRadius = new CornerRadius(14),
                Background = new SolidColorBrush(_services.ThemeManager.GetCardGlassColor()),
                Padding = new Thickness(16, 12, 16, 12)
            };
            var stack = new StackPanel { Spacing = 6 };
            var headRow = new Grid();
            headRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            headRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var meta = new TextBlock
            {
                Text = $"{cur.DeviceName} · {cur.CreatedAt:MM-dd HH:mm}" +
                       (string.IsNullOrWhiteSpace(cur.Model) ? "" : $" · {cur.Model}") +
                       (cur.LatencyMs > 0 ? $" · {cur.LatencyMs} ms" : ""),
                FontSize = 11.5,
                Foreground = new SolidColorBrush(palette.Ink3),
                VerticalAlignment = VerticalAlignment.Center
            };
            headRow.Children.Add(meta);
            if (cur.Id > 0)
            {
                var detailBtn = new Button { Content = "详情", FontSize = 11, Padding = new Thickness(8, 2, 8, 2), CornerRadius = new CornerRadius(6) };
                detailBtn.Click += async (_, _) =>
                {
                    var detail = await _services.ApiClient.GetAiTurnDetailAsync(cur.Id);
                    var dlg = new ContentDialog
                    {
                        RequestedTheme = DialogLook.Theme, Foreground = DialogLook.Ink, BorderBrush = DialogLook.Line, CornerRadius = DialogLook.Corner,
                        Title = $"AI 对话详情（{cur.DeviceName}）",
                        Content = new ScrollViewer
                        {
                            MaxHeight = 400,
                            Content = new TextBlock
                            {
                                Text = string.IsNullOrWhiteSpace(detail) ? $"问：{cur.Question}\n答：{cur.Answer}" : detail,
                                TextWrapping = TextWrapping.Wrap,
                                IsTextSelectionEnabled = true,
                                FontSize = 13
                            }
                        },
                        CloseButtonText = "关闭",
                        XamlRoot = XamlRoot
                    };
                    await dlg.ShowAsync();
                };
                Grid.SetColumn(detailBtn, 1);
                headRow.Children.Add(detailBtn);
            }
            stack.Children.Add(headRow);
            stack.Children.Add(new TextBlock { Text = $"问：{cur.Question}", FontSize = 14, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap, Foreground = new SolidColorBrush(palette.Ink) });
            stack.Children.Add(new TextBlock { Text = $"答：{cur.Answer}", FontSize = 13, Foreground = new SolidColorBrush(palette.Ink2), TextWrapping = TextWrapping.Wrap });
            card.Child = stack;
            AiHistoryStack.Children.Add(card);
        }
    }

    private AiModeConfig BuildCurrentAiDraft()
    {
        var protocol = (AiProtocolCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "chat";
        var fallback = (AiVoiceFallbackCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "";
        // 设备列表可能暂时读不到，保留表单里无法操作的已选音箱。
        var targets = (_loadedAiConfig?.Devices ?? []).Where(d => !_aiDeviceControls.ContainsKey(d.Id)).ToList();
        foreach (var kv in _aiDeviceControls)
        {
            if (kv.Value.Enabled.IsOn)
            {
                targets.Add(new AiTargetDevice(kv.Key, kv.Value.Continuous.IsChecked == true));
            }
        }
        return new AiModeConfig(
            Enabled: AiEnabledToggle.IsOn,
            Provider: protocol,
            BaseUrl: AiBaseUrlBox.Text.Trim(),
            Model: AiModelBox.Text.Trim(),
            TriggerPhrase: string.IsNullOrWhiteSpace(AiTriggerBox.Text) ? "进入 AI 模式" : AiTriggerBox.Text.Trim(),
            SystemPrompt: AiPromptBox.Text.Trim(),
            HasApiKey: (_loadedAiConfig?.HasApiKey == true) || !string.IsNullOrWhiteSpace(AiApiKeyBox.Password),
            Identity: AiIdentityBox.Text.Trim(),
            WaitCue: AiWaitCueToggle.IsOn,
            MusicSkill: AiMusicSkillToggle.IsOn,
            SpeechKind: _selectedSpeechKind,
            SpeechUrl: AiVoiceUrlBox.Text.Trim(),
            SpeechModel: AiVoiceModelBox.Text.Trim(),
            SpeechVoice: AiVoiceNameBox.Text.Trim(),
            SpeechStyle: AiVoiceStyleBox.Text.Trim(),
            SpeechHasKey: (_loadedAiConfig?.SpeechHasKey == true) || !string.IsNullOrWhiteSpace(AiVoiceApiKeyBox.Password),
            Fallback: fallback,
            Devices: targets,
            StreamReady: _loadedAiConfig?.StreamReady ?? false,
            Triggers: _loadedAiConfig?.Triggers is not { } triggers ? null :
                AiOpenersBox.Text == string.Join("、", triggers) ? triggers : AiOpeners());
    }

    private int ComputeWeekdaysMask()
    {
        var mask = 0;
        if (DaySunCheck.IsChecked == true) mask |= 1 << 0;
        if (DayMonCheck.IsChecked == true) mask |= 1 << 1;
        if (DayTueCheck.IsChecked == true) mask |= 1 << 2;
        if (DayWedCheck.IsChecked == true) mask |= 1 << 3;
        if (DayThuCheck.IsChecked == true) mask |= 1 << 4;
        if (DayFriCheck.IsChecked == true) mask |= 1 << 5;
        if (DaySatCheck.IsChecked == true) mask |= 1 << 6;
        return mask == 0 ? 0b0111110 : mask;
    }

    private void OnAlarmRepeatChanged(object sender, SelectionChangedEventArgs e)
    {
        if (WeekdaysRow is null) return;
        var tag = (AlarmRepeatCombo.SelectedItem as ComboBoxItem)?.Tag as string;
        WeekdaysRow.Visibility = tag == "weekdays" ? Visibility.Visible : Visibility.Collapsed;
    }

    private void OnAlarmVolumeChanged(object sender, Microsoft.UI.Xaml.Controls.Primitives.RangeBaseValueChangedEventArgs e)
    {
        if (AlarmVolumeValueText is null) return;
        var volume = (int)Math.Round(e.NewValue);
        AlarmVolumeTitleText.Visibility = volume == 0 ? Visibility.Collapsed : Visibility.Visible;
        AlarmVolumeValueText.Text = volume == 0 ? "沿用当前音量" : $"{volume}%";
    }

    private void UpdateAlarmSaveButton()
        => SaveAlarmBtn.IsEnabled = !_savingAlarm && !_alarmSources.Loading && _alarmSpeakers.Count > 0 &&
            (AlarmSongPanel.Visibility != Visibility.Visible || _alarmSong.Ready is not null);

    private void SetAlarmSource(AlarmSourceOption? original)
    {
        _originalAlarmSource = original;
        var kind = original?.Category ?? "favorites";
        _settingAlarmKind = true;
        SelectComboByTag(AlarmSourceKindCombo, kind);
        _settingAlarmKind = false;
        _ = PopulateAlarmSourceTargetsAsync(kind);
    }

    private async void OnAlarmSourceKindChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_settingAlarmKind || AlarmSongPanel is null) return;
        var kind = (AlarmSourceKindCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "favorites";
        await PopulateAlarmSourceTargetsAsync(kind);
    }

    private async Task PopulateAlarmSourceTargetsAsync(string kind)
    {
        var version = _alarmSources.BeginLoad();
        UpdateAlarmSaveButton();
        AlarmSourceTargetCombo.Items.Clear();
        AlarmSourceTargetCombo.Visibility = kind is "list" or "chart" ? Visibility.Visible : Visibility.Collapsed;
        var original = _originalAlarmSource?.Category == kind ? _originalAlarmSource : null;
        AlarmSongPanel.Visibility = kind == "track" ? Visibility.Visible : Visibility.Collapsed;
        _alarmSong.Reset(original);
        AlarmQueryBox.Text = string.Empty;
        ResetAlarmSearch();
        if (kind == "track")
        {
            _alarmSources.Complete(version, [], null);
            UpdateAlarmSaveButton();
            return;
        }
        var choices = new List<AlarmSourceOption>();
        var failed = false;
        try { await LoadAlarmChoicesAsync(kind, choices); }
        catch (Exception) { failed = true; }
        if (!_alarmSources.Complete(version, choices, original)) return;
        if (failed) SpeakerFeedbackText.Text = "候选来源未能全部读取，请重新选择来源类型以重试。";
        foreach (var item in _alarmSources.Items)
            AlarmSourceTargetCombo.Items.Add(new ComboBoxItem { Content = item.Display ?? item.Label });
        AlarmSourceTargetCombo.SelectedIndex = _alarmSources.SelectedIndex;
        UpdateAlarmSaveButton();
    }

    private async Task LoadAlarmChoicesAsync(string kind, List<AlarmSourceOption> choices)
    {
        if (kind == "list")
        {
            var lists = await _services.ActiveRepository.GetPlaylistsAsync();
            foreach (var pl in lists)
            {
                var refJson = JsonSerializer.Serialize(new { list_id = pl.Id });
                choices.Add(new("list", refJson, pl.Name, $"{pl.Name}（{pl.DisplayTrackCount} 首）"));
            }
        }
        else if (kind == "chart")
        {
            var plats = await _services.ApiClient.GetChartPlatformsAsync();
            foreach (var p in plats)
            {
                var charts = await _services.ApiClient.GetChartsOfPlatformAsync(p.Key);
                foreach (var c in charts)
                {
                    var refJson = JsonSerializer.Serialize(new { platform = p.Key, chart_key = c.Key });
                    choices.Add(new("chart", refJson, $"{p.Name} · {c.Title}"));
                }
            }
        }
    }

    private int ResetAlarmSearch()
    {
        var version = _alarmSong.BeginSearch();
        AlarmHits.ItemsSource = null;
        AlarmSearchStatus.Visibility = Visibility.Collapsed;
        AlarmSearchBtn.IsEnabled = !string.IsNullOrWhiteSpace(AlarmQueryBox.Text);
        AlarmSongStatus.Text = _alarmSong.Ready is { } song ? $"已选：{song.Label}" : "请搜索并选择一首歌";
        UpdateAlarmSaveButton();
        return version;
    }

    private async void OnAlarmQueryKeyDown(object sender, Microsoft.UI.Xaml.Input.KeyRoutedEventArgs e)
    {
        if (e.Key != global::Windows.System.VirtualKey.Enter) return;
        e.Handled = true;
        await SearchAlarmSongsAsync();
    }

    private async void OnAlarmSearchClick(object sender, RoutedEventArgs e) => await SearchAlarmSongsAsync();

    private async Task SearchAlarmSongsAsync()
    {
        var query = AlarmQueryBox.Text.Trim();
        if (query.Length == 0 || !AlarmSearchBtn.IsEnabled) return;
        var version = ResetAlarmSearch();
        AlarmSearchBtn.IsEnabled = false;
        AlarmSearchStatus.Text = "正在搜索…";
        AlarmSearchStatus.Visibility = Visibility.Visible;
        try
        {
            var result = await _services.ActiveRepository.SearchAsync(query);
            if (!_alarmSong.IsCurrent(version)) return;
            var hits = result.LocalTracks.Where(t => t.CanPlay).Select(t => AlarmSourceOption.FromSong(t, online: false))
                .Concat(result.OnlineTracks.Where(t => t.CanPlay).Select(t => AlarmSourceOption.FromSong(t, online: true))).ToList();
            AlarmHits.ItemsSource = hits;
            var errors = string.Join(" · ", new[] { result.LibraryError, result.OnlineError }.Where(x => !string.IsNullOrWhiteSpace(x)));
            AlarmSearchStatus.Text = errors.Length > 0 ? errors : hits.Count == 0 ? "没找到歌曲，请换个关键词" : "";
            AlarmSearchStatus.Visibility = AlarmSearchStatus.Text.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
        }
        catch (Exception ex)
        {
            if (_alarmSong.IsCurrent(version)) AlarmSearchStatus.Text = $"搜索失败：{ex.Message}";
        }
        finally { if (_alarmSong.IsCurrent(version)) AlarmSearchBtn.IsEnabled = true; }
    }

    private async void OnAlarmHitClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is not AlarmSourceOption song || !AlarmHits.Items.Contains(song)) return;
        var selection = _alarmSong.SelectAsync(song, json => _services.ApiClient.PrepareAlarmAsync(json));
        UpdateAlarmSaveButton();
        if (!selection.IsCompleted) AlarmSongStatus.Text = $"已选：{song.Label} · 正在核验并缓存在线音源…";
        var result = await selection;
        if (result is null) return;
        AlarmSongStatus.Text = result.Ok ? $"已选：{song.Label} · {result.Message}"
            : $"{song.Label} 准备失败：{result.Message}。再次点击这首歌可重试。";
        UpdateAlarmSaveButton();
    }

    private async void OnCreateAlarmClick(object sender, RoutedEventArgs e)
    {
        if (_alarmSources.Loading || _savingAlarm) return;
        if (_alarmSpeakers.Count == 0)
        {
            SpeakerFeedbackText.Text = "目前没有授权给你管理闹钟的音箱，请管理员在网页端分配。";
            return;
        }
        var idx = AlarmDeviceCombo.SelectedIndex;
        if (idx < 0 || idx >= _alarmSpeakers.Count)
        {
            SpeakerFeedbackText.Text = "请先选择目标音箱。";
            return;
        }
        var deviceId = _alarmSpeakers[idx].DeviceId;
        var hour = int.TryParse(AlarmHourBox.Text, out var h) ? Math.Clamp(h, 0, 23) : 7;
        var min = int.TryParse(AlarmMinBox.Text, out var m) ? Math.Clamp(m, 0, 59) : 30;
        var repeat = (AlarmRepeatCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "cn_workday";
        var sourceKind = (AlarmSourceKindCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "favorites";
        // T1：严格按 Go internal/alarm/service.go SourceRef JSON 序列化生成 source_ref
        var sourceRef = "{}";
        var sourceLabel = (AlarmSourceKindCombo.SelectedItem as ComboBoxItem)?.Content?.ToString() ?? "我的收藏";
        if (sourceKind == "favorites" && _originalAlarmSource is { Kind: "favorites" } saved)
        {
            sourceRef = saved.RefJson;
            sourceLabel = saved.Label;
        }
        else if (sourceKind == "track")
        {
            if (_alarmSong.Ready is not { } song) return;
            sourceKind = song.Kind;
            sourceRef = song.RefJson;
            sourceLabel = song.Label;
        }
        else if (sourceKind != "favorites")
        {
            if (AlarmSourceTargetCombo.SelectedIndex < 0 || AlarmSourceTargetCombo.SelectedIndex >= _alarmSources.Items.Count)
            {
                SpeakerFeedbackText.Text = "请先选择具体的歌单、榜单或单曲作为闹钟音源。";
                return;
            }
            var picked = _alarmSources.Items[AlarmSourceTargetCombo.SelectedIndex];
            sourceKind = picked.Kind;
            sourceRef = picked.RefJson;
            sourceLabel = picked.Label;
        }
        var endParts = ((AlarmEndModeCombo.SelectedItem as ComboBoxItem)?.Tag as string)?.Split(':');
        if (endParts is not { Length: 2 } || !int.TryParse(endParts[1], out var endVal)) return;
        var endMode = endParts[0];
        var conflict = (AlarmConflictCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "interrupt";
        var vol = (int)Math.Round(AlarmVolumeSlider.Value);
        var mask = repeat == "daily" ? 0b1111111 : ComputeWeekdaysMask();
        var serverRepeat = repeat == "daily" ? "weekdays" : repeat;

        _savingAlarm = true;
        UpdateAlarmSaveButton();
        var editingId = _editingAlarmId;
        ApiActionResult res;
        if (_editingAlarmId.HasValue)
        {
            var draft = new AlarmDraftModel(
                string.IsNullOrWhiteSpace(AlarmNameBox.Text) ? "音乐闹钟" : AlarmNameBox.Text.Trim(),
                _editingAlarmEnabled, deviceId, hour, min, serverRepeat, mask, sourceKind, sourceRef, sourceLabel,
                AlarmShuffleCheck.IsChecked == true, endMode, endVal, vol,
                AlarmRestoreVolCheck.IsChecked == true, conflict, AlarmFallbackToneCheck.IsChecked == true);
            res = await _services.ApiClient.UpdateAlarmAsync(_editingAlarmId.Value, draft);
        }
        else
        {
            res = await _services.ApiClient.CreateAlarmAsync(
                AlarmNameBox.Text, deviceId, hour, min, serverRepeat, sourceLabel, vol,
                weekdaysMask: mask, sourceKind: sourceKind, shuffle: AlarmShuffleCheck.IsChecked == true,
                endMode: endMode, endValue: endVal, restoreVolume: AlarmRestoreVolCheck.IsChecked == true,
                fallbackTone: AlarmFallbackToneCheck.IsChecked == true, conflictMode: conflict, sourceRef: sourceRef);
        }

        _savingAlarm = false;
        UpdateAlarmSaveButton();
        SpeakerFeedbackText.Text = res.Message;
        if (res.Ok)
        {
            if (editingId == _editingAlarmId) ResetAlarmForm();
            await RenderAlarmsAsync();
        }
    }

    private bool AiChanged(AiModeConfig draft) => _aiBaseline is not null &&
        draft.HasChangesFrom(_aiBaseline, AiApiKeyBox.Password.Length > 0, AiVoiceApiKeyBox.Password.Length > 0);

    private void UpdateAiSaveButton()
    {
        var editable = !_savingAi && _aiBaseline is not null;
        AiEditorScroll.IsEnabled = AiEnabledToggle.IsEnabled = editable;
        SaveAiBtn.IsEnabled = editable && AiChanged(BuildCurrentAiDraft());
    }

    private async void OnSaveAiConfigClick(object sender, RoutedEventArgs e)
    {
        if (_savingAi || _aiBaseline is null || !_services.CanSettings) return;
        var draft = BuildCurrentAiDraft();
        if (!AiChanged(draft)) return;
        _savingAi = true;
        UpdateAiSaveButton();
        try
        {
            var res = await _services.ApiClient.SaveAiConfigAsync(draft, AiApiKeyBox.Password, AiVoiceApiKeyBox.Password);
            SpeakerFeedbackText.Text = res.Message;
            if (!res.Ok) return;
            AiApiKeyBox.Password = AiVoiceApiKeyBox.Password = string.Empty;
            await RenderAiAsync();
        }
        finally
        {
            _savingAi = false;
            UpdateAiSaveButton();
        }
    }

    private async void OnFetchAiModelsClick(object sender, RoutedEventArgs e)
    {
        var draft = BuildCurrentAiDraft();
        var models = await _services.ApiClient.FetchAiModelsAsync(draft.Provider, draft.BaseUrl, AiApiKeyBox.Password, draft.HasApiKey);
        if (models.Count == 0)
        {
            SpeakerFeedbackText.Text = "未获取到模型列表，请检查服务地址、协议与 API Key。";
            return;
        }
        AiFetchedModelsCombo.ItemsSource = models;
        AiFetchedModelsCombo.Visibility = Visibility.Visible;
        if (string.IsNullOrWhiteSpace(AiModelBox.Text)) AiModelBox.Text = models[0];
        SpeakerFeedbackText.Text = $"已获取 {models.Count} 个可用模型。";
    }

    private void OnFetchedModelPicked(object sender, SelectionChangedEventArgs e)
    {
        if (AiFetchedModelsCombo.SelectedItem is string m && !string.IsNullOrWhiteSpace(m))
        {
            AiModelBox.Text = m;
        }
    }

    private async void OnAskAiDemoClick(object sender, RoutedEventArgs e)
    {
        var q = AiTestQuestionBox.Text.Trim();
        if (string.IsNullOrEmpty(q)) return;
        var draft = BuildCurrentAiDraft();
        var res = await _services.ApiClient.AskAiDemoAsync(q, _speakers.FirstOrDefault()?.Name ?? "音箱", draft, AiApiKeyBox.Password);
        AiTestReplyText.Visibility = Visibility.Visible;
        AiTestReplyText.Text = res.Message;
        SpeakerFeedbackText.Text = res.Ok ? "模型连接测试完成。" : res.Message;
    }

    private async void OnPreviewAiMusicClick(object sender, RoutedEventArgs e)
    {
        var clue = AiMusicClueBox.Text.Trim();
        if (string.IsNullOrEmpty(clue)) return;
        var draft = BuildCurrentAiDraft();
        var res = await _services.ApiClient.PreviewAiMusicAsync(clue, _speakers.FirstOrDefault()?.DeviceId ?? "", draft, AiApiKeyBox.Password);
        AiMusicPreviewResultText.Text = res.Message;
        SpeakerFeedbackText.Text = res.Ok ? "AI 找歌试找完成。" : res.Message;
    }

    private async void OnPreviewAiVoiceClick(object sender, RoutedEventArgs e)
    {
        var text = AiVoiceSampleBox.Text.Trim();
        if (string.IsNullOrEmpty(text)) return;
        var draft = BuildCurrentAiDraft();
        var devId = (AiVoicePreviewTargetCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "";
        var (ok, msg, audioBytes, contentType) = await _services.ApiClient.PreviewAiVoiceWithAudioAsync(draft, text, devId, AiVoiceApiKeyBox.Password);
        if (ok && audioBytes is { Length: > 0 })
        {
            var played = await _services.PlayPreviewAudioBytesAsync(audioBytes, contentType);
            SpeakerFeedbackText.Text = played ? "正在电脑本机播放 AI 语音试听…" : "已收到语音流，但本机音频播放失败。";
            return;
        }
        SpeakerFeedbackText.Text = msg;
    }

    private async void OnSyncXiaomiClick(object sender, RoutedEventArgs e)
    {
        var res = await _services.ApiClient.SyncSpeakersFromXiaomiAsync();
        SpeakerFeedbackText.Text = res.Message;
        await RefreshAllAsync();
    }

    private static void SelectComboByTag(ComboBox cb, string tag)
    {
        for (var i = 0; i < cb.Items.Count; i++)
        {
            if (cb.Items[i] is ComboBoxItem ci && string.Equals(ci.Tag as string, tag, StringComparison.OrdinalIgnoreCase))
            {
                cb.SelectedIndex = i;
                return;
            }
        }
    }

    private void OnTabSpeakersClick(object sender, RoutedEventArgs e) => SwitchMainTab("speakers");
    private void OnTabAlarmsClick(object sender, RoutedEventArgs e) => SwitchMainTab("alarms");
    private void OnTabAiClick(object sender, RoutedEventArgs e) => SwitchMainTab("ai");
    private void OnAiSectionClick(object sender, RoutedEventArgs e) { if (sender is Button b && b.Tag is string s) SwitchAiSection(s); }
    private async void OnRefreshClick(object sender, RoutedEventArgs e) => await RefreshAllAsync();
}
