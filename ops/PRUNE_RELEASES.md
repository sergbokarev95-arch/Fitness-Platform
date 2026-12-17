# Safe VPS release retention

The 0.0.73 deployment first failed with ENOSPC. Old prepared releases occupied 23 GB of the 29 GB filesystem. Manual pruning reduced usage to 6.2 GB (22%); the owner then retried the same verified commit and confirmed /api/version 0.0.73.

Install the reviewed root-owned cleanup script and systemd drop-in manually from a trusted checkout; never execute a privileged script automatically from a changing app checkout.

```bash
sudo install -o root -g root -m 0755 ops/prune_releases.py /usr/local/sbin/trenday-prune-releases
sudo install -d -o root -g root -m 0755 /etc/systemd/system/trenday-deploy.service.d
sudo install -o root -g root -m 0644 ops/trenday-deploy-prune.conf /etc/systemd/system/trenday-deploy.service.d/20-prune.conf
sudo systemctl daemon-reload
sudo /usr/local/sbin/trenday-prune-releases
df -h /
```

The owner received an equivalent standalone inline installation command after the manual recovery. Confirm actual installation and output before treating it as active on VPS. The cleanup locks the same deploy lock, checks last-good against current, drops privileges to trenday before touching release directories, preserves current and the two most recent other ready SHA directories, and ignores bootstrap, incomplete, unrecognized, and symlink directories. It never removes DB data, backups, logs, repo, or persistent config. The optional ExecStartPost hook is nonfatal; if it fails, inspect the journal. Unit tests use isolated temporary directories and do not touch VPS. No change to deploy protection or signing checks.


**17.12.2026 — подтверждение владельцем автоочистки VPS:** установлен root-owned `ops/prune_releases.py` из проверенного коммита `1d9cc9acf03dea9b3cc5772e222f2c47686e009f` после проверки blob SHA `5593cbe0728c225d210c9693b22d5c3ffc9ce3a8`; systemd drop-in ExecStartPost успешно подключён. Скриншот журнала: `Already deployed 1d9cc9acf03dea9b3cc5772e222f2c47686e009f`, `CLEANUP OK; retained 3`, service finished successfully. df: 29G total, 6.2G used, 22G available, 22%. API подтверждает 0.0.73. Ручное вмешательство в VPS для обычных обновлений больше не требуется; наблюдать за диском и бэкапами в эксплуатации. Следующее: визуальная приёмка Дневника и кнопки заявок, дальнейшая UI/UX разработка.
