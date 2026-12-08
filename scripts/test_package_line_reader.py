#!/usr/bin/env python3
"""Compile the exact production buffered package-line reader with host I/O stubs.
Checks output equivalence, short/error reads, capacity boundaries and read counts.
No kernel is loaded. Not a hardware battery benchmark.
"""
from pathlib import Path
import subprocess,tempfile,unittest,re
ROOT=Path(__file__).resolve().parents[1]
class PackageReaderTest(unittest.TestCase):
    def test_production_stream_reader(self):
        source=(ROOT/'kernel/manager/package_line_reader.h').read_text()
        source=re.sub(r'^#include <linux/[^>]+>\n','',source,flags=re.M)
        harness=r'''
#include <assert.h>
#include <errno.h>
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
struct file { const char *data; size_t size, short_read, fail_at, calls; };
static ssize_t kernel_read(struct file *fp, void *out, size_t count, loff_t *off) {
    fp->calls++;
    if ((size_t)*off >= fp->fail_at) return -EIO;
    if ((size_t)*off >= fp->size) return 0;
    if (fp->short_read && count > fp->short_read) count=fp->short_read;
    if (count > fp->size-(size_t)*off) count=fp->size-(size_t)*off;
    memcpy(out,fp->data+*off,count); *off+=count; return (ssize_t)count;
}
'''
        cases=r'''
static void verify(const char *data, size_t size, size_t short_read) {
    struct file fp={data,size,short_read,SIZE_MAX,0};
    struct csu_package_reader reader={0};
    char output[256]; size_t expected_pos=0; unsigned lines=0;
    for (;;) {
        const char *newline=memchr(data+expected_pos,'\n',size-expected_pos);
        int ret=csu_next_package_line(&reader,&fp,output,sizeof(output));
        if (!newline) { assert(ret==(expected_pos<size ? -EINVAL : 0)); break; }
        assert(ret==1);
        size_t len=(size_t)(newline-(data+expected_pos));
        if(len>255) len=255;
        assert(strlen(output)==len);
        assert(memcmp(output,data+expected_pos,len)==0);
        expected_pos=(size_t)(newline-data)+1; lines++;
    }
    (void)lines;
}
int main(void) {
    verify("",0,0);
    verify("one 10100\ntwo 10200 x\n",strlen("one 10100\ntwo 10200 x\n"),0);
    const char *normal="first 10000 path flags\nsecond 20000 abc\npartial 777";
    verify(normal,strlen(normal),0);
    for(size_t n=1;n<=17;n++) verify(normal,strlen(normal),n);
    char verylong[5008];memset(verylong,'x',sizeof(verylong));verylong[5000]='\n';memcpy(verylong+5001,"b 3\n",4);
    verify(verylong,5005,7);
    verify("\n\nuid 1\n",8,1);
    struct file failure={normal,strlen(normal),8,8,0};
    struct csu_package_reader failed={0};char out[256];
    assert(csu_next_package_line(&failed,&failure,out,sizeof(out))==-EIO);
    struct file fp={"abc\n",4,1,SIZE_MAX,0};struct csu_package_reader small={0};char guard[3]={'X','X','Y'};
    assert(csu_next_package_line(&small,&fp,guard,2)==1);assert(guard[0]=='a'&&guard[1]==0&&guard[2]=='Y');
    struct csu_package_reader zero={0};assert(csu_next_package_line(&zero,&fp,out,0)==-EINVAL);
    srand(73);
    for(int k=0;k<80;k++) {
        char data[8192];size_t size=sizeof(data);
        for(size_t i=0;i<size;i++) data[i]=(rand()%17==0)?'\n':('a'+rand()%26);
        verify(data,size,(size_t)(1+rand()%1030));
    }
    size_t size=0;char *many=malloc(128000);assert(many);
    for(int i=0;i<1000;i++) size+=(size_t)sprintf(many+size,"com.example.p%d %d 0 /data/user/0/example flags seinfo gids\n",i,10000+i);
    struct file bulk={many,size,0,SIZE_MAX,0};struct csu_package_reader buffered={0};int records=0;
    while(csu_next_package_line(&buffered,&bulk,out,sizeof(out))>0) records++;
    assert(records==1000);assert(bulk.calls <= (size+1023)/1024+1);
    printf("PACKAGE_READER_OK records=%d bytes=%zu old_scan_read_calls=%zu new_read_calls=%zu; buffered-equivalence/error/short-read/long-line/random tests passed\n",records,size,size+1000+1,bulk.calls);
    free(many);return 0;
}
'''
        with tempfile.TemporaryDirectory(prefix='csu-package-test-') as td:
            d=Path(td);(d/'test.c').write_text(harness+source+cases)
            subprocess.run(['cc','-std=gnu11','-O2','-Wall','-Wextra','-Werror',str(d/'test.c'),'-o',str(d/'test')],check=True)
            result=subprocess.run([str(d/'test')],check=True,capture_output=True,text=True,timeout=10)
            print(result.stdout,end='')
    def test_incomplete_snapshot_cannot_prune_or_crown(self):
        s=(ROOT/'kernel/manager/throne_tracker.c').read_text()
        assert 'if (!complete_snapshot)\n        goto out;' in s
        assert s.index('if (!complete_snapshot)') < s.index('if (prune_only)')
        assert 'is_manager_apk(candidate_path)' in s
        assert 'kstrtou32(uid, 10, &parsed_uid)' in s
        assert 'queue_delayed_work' not in s
        assert 'struct csu_package_reader *reader = kzalloc' in s
        assert 'kfree(reader);' in s
        assert 'struct csu_package_reader reader = { 0 };' not in s
if __name__=='__main__':unittest.main()