import com.alibaba.fastjson2.JSONObject
import plus.junlong.appfork.script.ScriptUpdater

class UpdateScript implements ScriptUpdater {

    @Override
    Object checkUpdate(JSONObject manifest, JSONObject args) {
        def platform = manifest.platform as String

        if (!(platform in ['windows', 'mac', 'linux'])) {
            return null
        }

        def response = 'https://docs.docker.com/desktop/release-notes/'.toURL().text
        def matcher = response =~ '>([\\d.]+)</a>'
        if (!matcher.find()) {
            return null
        }
        def version = matcher.group(1)

        def artifacts = switch (platform) {
            case 'windows' -> [
                    [url: 'https://desktop.docker.com/win/main/amd64/Docker%20Desktop%20Installer.exe', arch: 'x64', type: 'exe'],
                    [url: 'https://desktop.docker.com/win/main/arm64/Docker%20Desktop%20Installer.exe', arch: 'arm64', type: 'exe']
            ]
            case 'mac' -> [
                    [name: 'Mac with Intel chip', url: 'https://desktop.docker.com/mac/main/amd64/Docker.dmg', arch: 'x64', type: 'dmg'],
                    [name: 'Mac with Apple chip', url: 'https://desktop.docker.com/mac/main/arm64/Docker.dmg', arch: 'arm64', type: 'dmg']
            ]
            case 'linux' -> [
                    [name: 'Linux DEB', url: 'https://desktop.docker.com/linux/main/amd64/docker-desktop-amd64.deb', arch: 'x64', type: 'deb'],
                    [name: 'Linux RPM', url: 'https://desktop.docker.com/linux/main/amd64/docker-desktop-x86_64.rpm', arch: 'x64', type: 'rpm'],
                    [name: 'Linux Arch', url: 'https://desktop.docker.com/linux/main/amd64/docker-desktop-x86_64.pkg.tar.zst', arch: 'x64', type: 'other']
            ]
            default -> null
        }
        if (artifacts == null) {
            return null
        }

        return [
                version  : version,
                artifacts: artifacts
        ]
    }

}