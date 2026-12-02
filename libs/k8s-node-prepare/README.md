## node 制备

尽可能支持手动制备和基于 https://github.com/kubernetes/autoscaler/tree/master/cluster-autoscaler 的自动制备。

所以这玩意儿应该是仅仅生成指令。

## node 加入集群

### 阿里云

操作系统选择: Alibaba Cloud Linux 3.2104 LTS 64位 等保2.0三级版

### 修改加入指令

在控制面板服务器执行

```shell
kubeadm token create --print-join-command
```

将对应参数调整到[配置文件](src/test/resources/local-build-join.txt)

### 确保[私仓配置文件](src/test/resources/local-build-registry.json)正确

### 确保[服务器配置文件](src/test/resources/local-build-ssh.json)正确

其中`ip`即为目标服务器 ip.

### 执行`CommandExecutorTest`

可能会失败，需要重复执行，完成后切记将临时注释的禁用标注改回来避免重复执行。

### 控制面收尾

```shell
kubectl -n kube-system rollout restart deployment coredns
```
