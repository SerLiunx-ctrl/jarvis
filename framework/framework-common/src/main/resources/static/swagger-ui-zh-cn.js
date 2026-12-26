(() => {
    const swagger = document.getElementById("swagger-ui");
    const labels = new Map(Object.entries({
        "Select a definition": "选择接口文档",
        "Explore": "打开",
        "Servers": "服务地址",
        "Server variables": "服务地址变量",
        "Filter by tag": "按标签筛选",
        "Filter by tag or path": "按标签或路径筛选",
        "Authorize": "授权",
        "Authorized": "已授权",
        "Available authorizations": "可用的授权方式",
        "Logout": "取消授权",
        "Close": "关闭",
        "Value:": "值：",
        "Copy to clipboard": "复制到剪贴板",
        "Copy to Clipboard": "复制到剪贴板",
        "Copy": "复制",
        "Try it out": "试用",
        "Cancel": "取消",
        "Execute": "执行",
        "Clear": "清空",
        "Reset": "重置",
        "Download": "下载",
        "Download file": "下载文件",
        "Expand all": "展开全部",
        "Collapse all": "折叠全部",
        "Expand operation": "展开接口",
        "Collapse operation": "折叠接口",
        "Parameters": "参数",
        "No parameters": "无参数",
        "Name": "名称",
        "Description": "说明",
        "Edit Value": "编辑请求值",
        "Example Value": "示例值",
        "Example": "示例",
        "Examples": "示例",
        "Example Description": "示例说明",
        "Request body": "请求体",
        "Request URL": "请求地址",
        "Request duration": "请求用时",
        "Response body": "响应体",
        "Response headers": "响应头",
        "Responses": "响应",
        "Server response": "服务端响应",
        "Code": "状态码",
        "Details": "详情",
        "Links": "链接",
        "No links": "无链接",
        "Media type": "内容类型",
        "Controls Accept header.": "设置 Accept 请求头。",
        "Headers": "响应头",
        "Schema": "数据结构",
        "Schemas": "数据结构",
        "Model": "数据模型",
        "Models": "数据模型",
        "required": "必填",
        "Required field is not provided": "缺少必填项",
        "Loading...": "正在加载…",
        "Failed to load API definition.": "接口文档加载失败。",
        "Undocumented": "文档未说明",
        "Error:": "错误：",
        "Successful response": "请求成功",
        "Please correct the following validation errors and try again.": "请修正以下校验错误后重试。",
    }));
    const excluded = "pre, code, textarea, .renderedMarkdown, .parameter__name, .prop-name, .model-title";
    const labelAttributes = ["aria-label", "title", "placeholder", "alt"];

    function translate() {
        const walker = document.createTreeWalker(swagger, NodeFilter.SHOW_TEXT);
        for (let node = walker.nextNode(); node; node = walker.nextNode()) {
            const value = node.nodeValue.trim();
            const label = labels.get(value);
            if (label && !node.parentElement.closest(excluded)) {
                node.nodeValue = node.nodeValue.replace(value, label);
            }
        }
        for (const element of swagger.querySelectorAll("[aria-label], [title], [placeholder], [alt]")) {
            for (const attribute of labelAttributes) {
                const label = labels.get(element.getAttribute(attribute));
                if (label) {
                    element.setAttribute(attribute, label);
                }
            }
        }
    }

    translate();
    new MutationObserver(translate).observe(swagger, {
        childList: true,
        subtree: true,
        characterData: true,
        attributes: true,
        attributeFilter: labelAttributes,
    });
})();
