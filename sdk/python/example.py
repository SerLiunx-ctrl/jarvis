"""读取授权库，用第一个库发起检索，并定位第一条命中对应的原文。"""

from jarvis import Jarvis

client = Jarvis.from_env()
libraries = client.list_knowledge_bases()["records"]
if libraries:
    library = libraries[0]["id"]
    results = client.search([library], "如何配置通知？", topK=3, strategy={"mode": "HYBRID"})
    for hit in results["records"]:
        print(hit["fileName"], hit["content"])
    if results["records"]:
        hit = results["records"][0]
        print(client.get_chunk_context(library, hit["documentId"], hit["chunkId"])["chunks"])
else:
    print("尚无可用的已授权知识库。")
