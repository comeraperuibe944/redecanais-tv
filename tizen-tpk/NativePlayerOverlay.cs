using System;
using System.Threading.Tasks;
using Tizen.Multimedia;
using Tizen.NUI;
using Tizen.NUI.BaseComponents;

namespace RedeCanaisTV
{
    public sealed class NativePlayerOverlay
    {
        private readonly Window _window;
        private readonly Action<Action> _postUi;
        private readonly Action<string, string, int, int> _onProgress;
        private readonly Action<bool> _onClosed;

        private Player _player;
        private View _hudRoot;
        private View _topBar;
        private View _bottomBar;
        private TextLabel _titleLabel;
        private TextLabel _statusLabel;
        private TextLabel _timeLabel;
        private View _progressTrack;
        private View _progressFill;

        private Tizen.NUI.Timer _hudHideTimer;
        private Tizen.NUI.Timer _progressTimer;
        private int _progressTicks;

        private string _currentPageUrl = "";
        private string _currentTitle = "";
        private bool _isVisible;
        private bool _isPaused;
        private int _durationMs;

        public bool IsVisible => _isVisible;

        public NativePlayerOverlay(
            Window window,
            Action<Action> postUi,
            Action<string, string, int, int> onProgress,
            Action<bool> onClosed)
        {
            _window = window;
            _postUi = postUi;
            _onProgress = onProgress;
            _onClosed = onClosed;
            BuildHud();
        }

        private void BuildHud()
        {
            var winSize = _window.Size;
            int w = (winSize != null && winSize.Width > 0) ? winSize.Width : 1920;
            int h = (winSize != null && winSize.Height > 0) ? winSize.Height : 1080;

            _hudRoot = new View
            {
                Size2D = new Size2D(w, h),
                Position2D = new Position2D(0, 0),
                BackgroundColor = new Color(0f, 0f, 0f, 0f)
            };

            _topBar = new View
            {
                Size2D = new Size2D(w, 110),
                Position2D = new Position2D(0, 0),
                BackgroundColor = new Color(0.05f, 0.05f, 0.1f, 0.78f)
            };
            _titleLabel = new TextLabel
            {
                Text = "RedeCanais TV",
                PointSize = 24f,
                TextColor = Color.White,
                Position2D = new Position2D(48, 28),
                Size2D = new Size2D(w - 96, 54)
            };
            _topBar.Add(_titleLabel);

            _bottomBar = new View
            {
                Size2D = new Size2D(w, 150),
                Position2D = new Position2D(0, h - 150),
                BackgroundColor = new Color(0.05f, 0.05f, 0.1f, 0.82f)
            };
            _statusLabel = new TextLabel
            {
                Text = "OK Play/Pause  •  ◀ ▶ -/+10s  •  Voltar Sair",
                PointSize = 18f,
                TextColor = new Color(0.75f, 0.75f, 0.88f, 1f),
                Position2D = new Position2D(48, 18),
                Size2D = new Size2D(w - 420, 36)
            };
            _timeLabel = new TextLabel
            {
                Text = "00:00 / 00:00",
                PointSize = 20f,
                TextColor = Color.White,
                HorizontalAlignment = HorizontalAlignment.End,
                Position2D = new Position2D(w - 360, 18),
                Size2D = new Size2D(312, 36)
            };
            _progressTrack = new View
            {
                Size2D = new Size2D(w - 96, 12),
                Position2D = new Position2D(48, 76),
                BackgroundColor = new Color(1f, 1f, 1f, 0.25f)
            };
            _progressFill = new View
            {
                Size2D = new Size2D(0, 12),
                Position2D = new Position2D(0, 0),
                BackgroundColor = new Color(0.48f, 0.36f, 0.96f, 1f)
            };
            _progressTrack.Add(_progressFill);
            _bottomBar.Add(_statusLabel);
            _bottomBar.Add(_timeLabel);
            _bottomBar.Add(_progressTrack);

            _hudRoot.Add(_topBar);
            _hudRoot.Add(_bottomBar);
            _hudRoot.Hide();
            _window.Add(_hudRoot);
        }

        public async Task<bool> StartAsync(string mediaUrl, string pageUrl, string title, int resumeMs)
        {
            StopInternal(false);

            _currentPageUrl = pageUrl ?? "";
            _currentTitle = string.IsNullOrWhiteSpace(title) ? "RedeCanais TV" : title.Trim();
            _isPaused = false;
            _durationMs = 0;

            try
            {
                _player = new Player();
                _player.UserAgent = "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.5 TV Safari/537.36";
                _player.Display = new Display(_window);
                _player.SetSource(new MediaUriSource(mediaUrl));
                _player.PlaybackCompleted += OnPlaybackCompleted;
                _player.ErrorOccurred += OnErrorOccurred;

                _isVisible = true;
                _titleLabel.Text = _currentTitle;
                _statusLabel.Text = "Carregando vídeo...";
                _timeLabel.Text = "00:00 / 00:00";
                _progressFill.Size2D = new Size2D(0, 12);
                _hudRoot.Show();
                _hudRoot.RaiseToTop();
                ShowHudTemporary();

                using (var cts = new System.Threading.CancellationTokenSource(TimeSpan.FromSeconds(10)))
                {
                    await _player.PrepareAsync(cts.Token);
                }

                try { _durationMs = _player.StreamInfo.GetDuration(); }
                catch { _durationMs = 0; }

                if (resumeMs > 5000 && _durationMs > 30000 && resumeMs < _durationMs - 5000)
                {
                    try { await _player.SetPlayPositionAsync(resumeMs, false); } catch { }
                }

                _player.Start();
                _statusLabel.Text = "OK Play/Pause  •  ◀ ▶ -/+10s  •  Voltar Sair";
                StartProgressTimer();
                ShowHudTemporary();
                return true;
            }
            catch
            {
                StopInternal(true);
                return false;
            }
        }

        public bool HandleKey(string keyName)
        {
            if (!_isVisible) return false;

            ShowHudTemporary();

            if (keyName == "XF86Back" || keyName == "BackSpace" || keyName == "Escape" || keyName == "Return_Back")
            {
                Close(false);
                return true;
            }

            if (_player == null) return true;

            if (keyName == "Return" || keyName == "Enter" || keyName == "KP_Enter" ||
                keyName == "XF86PlayPause" || keyName == "XF86Play" || keyName == "XF86Pause" || keyName == "space")
            {
                try
                {
                    if (_isPaused || _player.State == PlayerState.Paused)
                    {
                        _player.Start();
                        _isPaused = false;
                        _statusLabel.Text = "▶ Reproduzindo";
                    }
                    else if (_player.State == PlayerState.Playing)
                    {
                        _player.Pause();
                        _isPaused = true;
                        _statusLabel.Text = "⏸ Pausado  •  Pressione OK para continuar";
                    }
                }
                catch { }
                return true;
            }

            if (keyName == "Left" || keyName == "XF86Rewind")
            {
                SeekByMs(-10000);
                return true;
            }

            if (keyName == "Right" || keyName == "XF86FastForward")
            {
                SeekByMs(10000);
                return true;
            }

            return true;
        }

        private async void SeekByMs(int deltaMs)
        {
            if (_player == null) return;
            try
            {
                int cur = _player.GetPlayPosition();
                int target = Math.Max(0, cur + deltaMs);
                if (_durationMs > 0) target = Math.Min(_durationMs - 1000, target);
                await _player.SetPlayPositionAsync(target, false);
                UpdateHudTime(target, _durationMs);
            }
            catch { }
        }

        public void Close(bool completed)
        {
            if (!_isVisible) return;
            ReportCurrentProgress();
            StopInternal(true);
            _onClosed?.Invoke(completed);
        }

        private void StopInternal(bool hideHud)
        {
            _isVisible = false;
            try { _hudHideTimer?.Stop(); _hudHideTimer?.Dispose(); } catch { }
            _hudHideTimer = null;
            try { _progressTimer?.Stop(); _progressTimer?.Dispose(); } catch { }
            _progressTimer = null;

            if (_player != null)
            {
                try
                {
                    _player.PlaybackCompleted -= OnPlaybackCompleted;
                    _player.ErrorOccurred -= OnErrorOccurred;
                    if (_player.State == PlayerState.Playing || _player.State == PlayerState.Paused)
                    {
                        _player.Stop();
                    }
                    if (_player.State == PlayerState.Ready)
                    {
                        _player.Unprepare();
                    }
                    _player.Dispose();
                }
                catch { }
                _player = null;
            }

            if (hideHud)
            {
                try { _hudRoot?.Hide(); } catch { }
            }
        }

        private void ShowHudTemporary()
        {
            try
            {
                _topBar?.Show();
                _bottomBar?.Show();
            }
            catch { }

            try { _hudHideTimer?.Stop(); _hudHideTimer?.Dispose(); } catch { }
            _hudHideTimer = new Tizen.NUI.Timer(4500);
            _hudHideTimer.Tick += (s, e) =>
            {
                if (_isVisible && !_isPaused)
                {
                    try { _topBar?.Hide(); _bottomBar?.Hide(); } catch { }
                }
                return false;
            };
            _hudHideTimer.Start();
        }

        private void StartProgressTimer()
        {
            try { _progressTimer?.Stop(); _progressTimer?.Dispose(); } catch { }
            _progressTicks = 0;
            _progressTimer = new Tizen.NUI.Timer(1000);
            _progressTimer.Tick += (s, e) =>
            {
                if (!_isVisible || _player == null) return false;
                _progressTicks++;
                try
                {
                    int pos = _player.GetPlayPosition();
                    UpdateHudTime(pos, _durationMs);
                    if (_progressTicks % 10 == 0)
                    {
                        _onProgress?.Invoke(_currentPageUrl, _currentTitle, pos, _durationMs);
                    }
                }
                catch { }
                return true;
            };
            _progressTimer.Start();
        }

        private void ReportCurrentProgress()
        {
            if (_player == null || string.IsNullOrEmpty(_currentPageUrl)) return;
            try
            {
                int pos = _player.GetPlayPosition();
                _onProgress?.Invoke(_currentPageUrl, _currentTitle, pos, _durationMs);
            }
            catch { }
        }

        private void UpdateHudTime(int posMs, int durMs)
        {
            _timeLabel.Text = FormatMs(posMs) + " / " + FormatMs(durMs);
            if (durMs > 0 && _progressTrack != null)
            {
                int trackW = _progressTrack.Size2D.Width > 0 ? _progressTrack.Size2D.Width : 1808;
                int w = (int)Math.Round(trackW * Math.Min(1.0, Math.Max(0.0, (double)posMs / durMs)));
                _progressFill.Size2D = new Size2D(w, 12);
            }
        }

        private static string FormatMs(int ms)
        {
            if (ms <= 0) return "00:00";
            int totalSec = ms / 1000;
            int h = totalSec / 3600;
            int m = (totalSec % 3600) / 60;
            int s = totalSec % 60;
            return h > 0 ? $"{h}:{m:D2}:{s:D2}" : $"{m:D2}:{s:D2}";
        }

        private void OnPlaybackCompleted(object sender, EventArgs e)
        {
            _postUi?.Invoke(() => Close(true));
        }

        private void OnErrorOccurred(object sender, PlayerErrorOccurredEventArgs e)
        {
            _postUi?.Invoke(() => Close(false));
        }
    }
}
