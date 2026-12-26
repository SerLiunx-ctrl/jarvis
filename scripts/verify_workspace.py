"""在隔离的本机验收服务上验证文件、切片与迁移。需要 requests 和已就绪的本地 Ollama 模型。

本脚本会创建随机测试账号。仅在隔离服务上运行，勿指向日常开发环境。
"""
import hashlib
import os
import time
import uuid
import requests

PORT = int(os.environ.get('JARVIS_QA_PORT', '48081'))
URL = f'http://127.0.0.1:{PORT}/api'
s=requests.Session()
s.trust_env=False
def req(method,path,expect=None,**kw):
    r=s.request(method,URL+path,timeout=100,**kw)
    if (r.status_code!=expect if expect else r.status_code>=300):
        raise AssertionError((method,path,r.status_code,r.text[:450]))
    if expect and expect>=400: return r.json()
    assert r.json()['code']==200
    return r.json()['data']
def post(path,**body):return req('POST',path,json=body)
def get(path,**params):return req('GET',path,params=params)
def put(path,**body):return req('PUT',path,json=body)
def login():
    username='qa_'+uuid.uuid4().hex[:9]
    auth=dict(username=username,password=uuid.uuid4().hex)
    post('/auth/register',**auth)
    s.headers['Authorization']='Bearer '+post('/auth/login',**auth)['accessToken']
    return auth
K='/knowledge-bases'
D=K+'/documents'
F='/files'
def wait(check):
    for i in range(90):
        r=check()
        if r['status'] in ('READY','FAILED'):return r
        time.sleep(1)
    raise AssertionError(r)
def run():
    login()
    print('auth ok')
    lib=post(K,name='运维手册',chunkSizeCharacters=80,chunkOverlapCharacters=12)
    k=dict(knowledgeBaseId=lib['id'])
    other=post(K,name='产品资料')
    content=('# 设备手册\n\n设置 VFIO 直通之前应确认设备信息和机器型号。\n\n## 版本说明\n\n'+ '机型 3588 的网络设置需要在配置中心重新保存。设备测试完成之后可以关机。'*4).encode()
    files=dict(file=('设备部署指南.md',content,'text/markdown'))
    preview=req('POST',D+'/preview',files=files,data=k)
    assert preview['total']>1
    file=req('POST',F,files=files)
    assert file['sha256']==hashlib.sha256(content).hexdigest(),file
    f=dict(fileId=file['id'])
    put(F+'/organize',**f,folder='资料/运维',tags=['设备','测试'])
    assert get(F,tag='设备',folder='资料/运维',sha256=file['sha256'])['total']==1
    assert get(F,tag='测试x')['total']==0
    post(D+'/batch',action='LINK',ids=[file['id']],**k)
    doc=get(D,**k)['records'][0]
    unlinked = [req('POST', F, files={'file': (name, b'QA test', 'text/plain')})['id']
                for name in ['temporary-a.txt', 'temporary-b.txt']]
    # 引用检查失败时，其他文件的字节仍须可读。
    query = dict(fileIds=','.join(unlinked + [file['id']]))
    assert req('DELETE', F+'/batch', params=query, expect=409)['code'] == 6002
    for temp in unlinked:
        assert s.get(URL+F+'/download', params={'fileId':temp}, timeout=10).content == b'QA test'
    req('DELETE', F+'/batch', params=dict(fileIds=','.join(unlinked)))
    assert get(F)['total'] == 1
    q=dict(**k,documentId=doc['id'])
    def ready():
        current=wait(lambda:get(D+'/detail',**q))
        assert current['status']=='READY',current
        return current
    ready()
    print('upload, filter, preview, link, Ollama indexing ok')
    m=D+'/chunks/manage'
    editor=lambda:get(m,**q)
    def act(action,pos=0,**args):
        snap=editor()
        post(m,**q,revision=snap['revision'],action=action,chunkId=snap['chunks']['records'][pos]['id'],**args)
    old=editor()
    act('EDIT',content='手工更新 VFIO 内容，内存八个 G。',headingPath='更新')
    req('POST',m,expect=409,json=dict(**q,revision=old['revision'],action='RESET'))
    act('ADD',content='用于测试的人工新切片')
    act('EMBED',-1)
    act('MERGE',1)
    act('DELETE',-1)
    act('DISABLE',0)
    assert editor()['chunks']['records'][0]['disabled']
    search=dict(knowledgeBaseIds=[lib['id']],question='VFIO',topK=10)
    results=post(K+'/search',**search)
    assert not any('手工更新' in c['content'] for c in results['records']),results
    post(D+'/batch',**k,action='REINDEX',ids=[q['documentId']])
    ready()
    assert editor()['chunks']['records'][0]['disabled'] and '手工更新' in editor()['chunks']['records'][0]['content']
    act('ENABLE')
    assert any('手工更新' in c['content'] for c in post(K+'/search',**search)['records'])
    print('edit, optimistic conflict, add, merge, delete, disable, in-place re-embedding, cache ok')
    def migration(dim):
        job=post(K+'/rebuild',**k,embeddingModel='bge-m3',embeddingDimensions=dim)
        return wait(lambda:next(j for j in get(K+'/rebuild',**k)['records'] if j['id']==job['id']))
    bad=migration(768)
    assert bad['status']=='FAILED', bad
    assert get(K+'/detail',**k)['embeddingModel']=='nomic-embed-text'
    good=migration(1024)
    assert good['status']=='READY', good
    assert get(K+'/detail',**k)['embeddingModel']=='bge-m3'
    assert any('手工更新' in c['content'] for c in post(K+'/search',**search)['records'])
    print('failed 768 migration preserved prior index; BGE-M3 1024 switch preserved edits')
    replacement=dict(file=('revision.md','原件更新为第二版。'.encode(),'text/markdown'))
    req('POST',F+'/replace',expect=409,data=f,files=replacement)
    act('RESET')
    ready()
    new=req('POST',F+'/replace',data=f,files=replacement)
    assert new['currentVersion']==2
    ready()
    assert get(F+'/versions',**f)['total']==1
    assert '第二版' in editor()['chunks']['records'][0]['content']
    assert post(F+'/restore',**f,version=1)['currentVersion']==3
    ready()
    assert s.get(URL+F+'/download',params=f).content==content
    print('replace, manual protection, rollback and original bytes ok')
    assert get('/workspace/overview')['documents']==1
    totals = get('/workspace/library', **k)
    assert totals['documents']==1 and totals['chunks']>0 and totals['bytes']==len(content), totals
    assert get('/workspace/tasks',status='READY')['total']==1
    assert len(get('/workspace/charts')['growth'])==7
    saved=s.headers['Authorization']
    login()
    req('GET',m,expect=404,params=q)
    req('GET','/workspace/library',expect=404,params=k)
    req('DELETE',F+'/batch',expect=404,params=dict(fileIds=file['id']))
    req('GET',F+'/versions',expect=404,params=f)
    assert get('/workspace/overview')['documents']==0
    s.headers['Authorization']=saved
    post(D+'/batch',**k,action='UNLINK',ids=[q['documentId']])
    req('DELETE',F,params=f)
    req('DELETE', K, params=k)
    req('DELETE', K, params={'knowledgeBaseId':other['id']})
    print('overview, tasks, charts, ownership and cleanup ok')
if __name__=='__main__':run()
