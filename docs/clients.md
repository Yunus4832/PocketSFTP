# SFTP 客户端连接

## OpenSSH 公钥配对

已有 RSA 密钥（至少 2048 位）时，可直接用其路径替换下方的 `~/.ssh/pocketsftp`，跳过生成步骤。客户端需要支持 `rsa-sha2-256` 或 `rsa-sha2-512`，服务端不接受 RSA 的 SHA-1 签名。

每台电脑可创建一把独立的 Ed25519 密钥。私钥留在电脑上，已有密钥时跳过第一条命令。将示例 IP 换成手机显示的地址。

```sh
ssh-keygen -t ed25519 -f ~/.ssh/pocketsftp
ssh-keygen -lf ~/.ssh/pocketsftp.pub
sftp -o IdentitiesOnly=yes -i ~/.ssh/pocketsftp -P 8022 phone@192.168.1.20
```

首次连接时让手机保持在共享页面。核对手机显示的电脑公钥指纹，选择「仅本次」「拒绝」或「配对」。请求 40 秒后过期。「仅本次」只允许当前 SSH 连接，客户端另开连接时会重新请求。配对按文件夹和公钥指纹保存，IP 和设备备注不参与认证。点「已配对设备」可撤销，撤销时会停止共享。私钥遗失时请立即撤销。

## Yazi

在本机的 `~/.config/yazi/vfs.toml` 添加以下段落。示例使用无口令密钥。若私钥设有口令，可先用 `ssh-add` 加载到 SSH Agent，再省略 `key_file` 一行。

```toml
[sftp.phone]
host = "192.168.1.20"
port = 8022
user = "phone"
key_file = "~/.ssh/pocketsftp"
```

重新启动 Yazi 后执行 `yazi sftp://phone`。

在 Yazi 中按 `r` 重命名，按 `Shift+D` 确认永久删除。上述操作需要手机端开启「允许修改和删除」。小写 `d` 使用回收站，SFTP 不支持此操作。
