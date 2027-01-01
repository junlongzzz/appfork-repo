import com.alibaba.fastjson2.JSONObject
import groovy.json.JsonSlurper
import plus.junlong.appfork.script.ScriptUpdater
import plus.junlong.appfork.script.ScriptVars

import java.net.http.HttpRequest
import java.net.http.HttpResponse

class UpdateScript implements ScriptUpdater {

    @Override
    Object checkUpdate(JSONObject manifest, JSONObject args) {
        def platform = manifest.platform as String

        def repo = switch (platform) {
            case 'windows', 'linux', 'mac' -> 'listen1_desktop'
            case 'android' -> 'listen1_mobile'
            case 'extensions' -> 'listen1_chrome_extension'
            default -> null
        }
        if (!repo) {
            return null
        }

        def apiUrl = "https://api.github.com/repos/listen1/${repo}/releases/latest"
        def request = ScriptVars.newRequestBuilder()
                .uri(URI.create(apiUrl))
                .header('Accept', 'application/vnd.github+json')
                .header('X-GitHub-Api-Version', '2022-11-28')
                .GET()
        def token = ScriptVars.githubToken()
        if (token != null) {
            request.header('Authorization', "Bearer ${token}")
        }
        def response = ScriptVars.HTTP_CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("GitHub API ${apiUrl} 返回 HTTP ${response.statusCode()}")
        }
        def result = new JsonSlurper().parseText(response.body())
        def tagName = result.tag_name as String
        def version = tagName.replaceFirst('[vV]', '')

        def artifacts = []
        if (platform == 'extensions') {
            artifacts = [
                    [name: 'Install on Chrome', url: 'https://chrome.google.com/webstore/detail/listen-1/indecfegkejajpaipjipfkkbedgaodbp', type: 'web'],
                    [name: 'Install on Microsoft Edge', url: 'https://microsoftedge.microsoft.com/addons/detail/bcneiehcbgahghfmgigmblcgkhihehad', type: 'web'],
                    [name: 'Install on FireFox', url: 'https://addons.mozilla.org/zh-CN/firefox/addon/listen1/', type: 'web']
            ]
        } else {
            for (asset in result.assets) {
                def name = asset.name as String
                if (name.endsWithIgnoreCase('.yml') ||
                        name.endsWithIgnoreCase('.blockmap') ||
                        !name.containsIgnoreCase(platform == 'windows' ? '_win' : (platform == 'linux' ? '_linux' : (platform == 'mac' ? '_mac' : '.apk')))
                ) {
                    continue
                }
                artifacts << [name: name, url: asset.browser_download_url]
            }
        }
        return [version: version, artifacts: artifacts]
    }

}
